package frontier.devtest;

import frontier.*;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static frontier.DairyJob.Phase.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** Disposable server only. No NPC movement or job advancement by the test. */
@EventBusSubscriber(modid="frontier_devtest")
public final class DairyServerTest {
    private static final String STEP = System.getProperty("frontier.f1.disposable");
    private static final UUID OWNER = UUID.fromString("f1000000-0000-4000-8000-000000000001");
    private static final BlockPos BASE = new BlockPos(1600, 200, 1600);
    private static final BlockPos CORE = BASE.offset(6,1,11), WORK = BASE.offset(10,0,4),
            COW = BASE.offset(25,0,4), BARREL = BASE.offset(14,0,11);
    private static int tick, blocked, walked;
    private static boolean started, tested;
    private static ServerLevel level;
    private static ServerPlayer owner;
    private static DairyJob job;
    private static Entity cow, npc;
    private static Object calendar;
    private static Vec3 last;
    private static FluidStack withdrawn;
    private static DairyJob.Phase previous;
    private static ChestBlockEntity chest() { return (ChestBlockEntity) level.getBlockEntity(WORK); }
    private static IFluidHandler tank() { return (IFluidHandler)read(level.getBlockEntity(BARREL),"getInventory"); }
    private static ItemStack item(String id) { return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id))); }
    private static Object read(Object object,String method) {
        try { return object.getClass().getMethod(method).invoke(object); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static int uses(Entity cow) { return (int)read(cow,"getUses"); }
    private static long cooldown(Entity cow) { return (long)read(cow,"getProductsCooldown"); }
    private static boolean ready(Entity cow) { return (boolean)read(cow,"isReadyForAnimalProduct"); }
    private static boolean poured(IFluidHandler tank,int before) {
        var fluid=tank.getFluidInTank(0);
        return fluid.getAmount()==before+1000 && BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString().equals("minecraft:milk");
    }
    private static boolean bucket(ItemStack stack,boolean filled) {
        if(stack.getCount()!=1 || !stack.is(item("tfc:wooden_bucket").getItem()) || !"F1-17".equals(stack.getHoverName().getString())) return false;
        var tank=stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.ITEM);
        return tank!=null && (filled ? poured(tank,0) : tank.getFluidInTank(0).isEmpty());
    }
    private static void set(Object target, String method, Class<?> type, Object value) throws Exception {
        target.getClass().getMethod(method, type).invoke(target, value);
    }
    private static long now() { return (long) read(calendar, "getTicks"); }
    private static void require(boolean good, String message) { if (!good) throw new AssertionError(message); }
    private static void reject(String name, Runnable operation) {
        try { operation.run(); } catch (IllegalArgumentException expected) {
            System.out.println("F1 reject "+name+" phase="+job.phase()+(cow==null?"":" uses="+uses(cow)));
            return;
        }
        throw new AssertionError(name);
    }

    private static void seed() throws Exception {
        require(job.phase()==FREE && SettlementRoster.get(level).towns().isEmpty(), "new world");
        long daytime = level.getDayTime();
        set(calendar,"skipForwardBy",long.class,Math.floorMod(1500L-daytime,24000L));
        for (var p : BlockPos.betweenClosed(BASE.below(),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        if (Wave3Post.ENABLED) {
            Wave3Post.seed(level,owner,CORE);
        } else {
            for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) {
                level.setBlock(CORE.offset(x,-1,z),Frontier.FACTORIA_FRAME.get().defaultBlockState(),2);
                level.setBlock(CORE.offset(x,1,z),Frontier.FACTORIA_ROOF.get().defaultBlockState(),2);
                if (x*z!=0) level.setBlock(CORE.offset(x,0,z),Frontier.FACTORIA_FRAME.get().defaultBlockState(),2);
            }
            level.setBlock(CORE,Frontier.FACTORIA_CORE.get().defaultBlockState(),3);
            var core=(FactoriaCoreBlockEntity)level.getBlockEntity(CORE);
            core.setOwnerOnPlacement(owner);
            require(core.refresh(),"formed");
        }
        var cash=CORE.offset(Wave3Post.ENABLED?6:4,-1,0);
        level.setBlock(cash,Blocks.CHEST.defaultBlockState(),3);
        var treasury=(ChestBlockEntity)level.getBlockEntity(cash);
        if (!Wave3Post.ENABLED) treasury.setItem(0,item("numismatics:cog").copyWithCount(4));
        var foot=BASE.offset(2,0,4);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(foot,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(foot.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(BARREL,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("tfc:wood/barrel/oak")).defaultBlockState(),3);
        if (!Wave3Post.ENABLED) SettlementRoster.get(level).ensure(CORE.asLong(),OWNER);
        var context=SettlementService.context(owner,CORE,Wave3Post.ENABLED);
        SettlementService.bindTreasury(context,cash);
        SettlementService.registerHome(context,foot);
        if (Wave3Post.ENABLED) {
            // Actual denominations of five early sales, withhold one spur for the negative control.
            treasury.setItem(0,item("numismatics:sprocket").copyWithCount(2));
            treasury.setItem(1,item("numismatics:bevel"));
            treasury.setItem(2,item("numismatics:spur").copyWithCount(23));
            require(SettlementService.balance(context)==63,"funds before vacancy");
            reject("63 spur",()->SettlementService.vacancy(context,"husbandry",foot,WORK));
            treasury.setItem(2,item("numismatics:spur").copyWithCount(24));
            require(SettlementService.balance(context)==64,"funds at vacancy");
        }
        var v=SettlementService.vacancy(context,"husbandry",foot,WORK);
        UUID worker=SettlementService.invite(context,v.id());
        SettlementService.hire(context,worker);
        cow=BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("tfc:cow")).create(level);
        cow.setPos(Vec3.atBottomCenterOf(COW));
        ((Mob)cow).setNoAi(true);
        ((Mob)cow).setPersistenceRequired();
        require(level.addFreshEntity(cow),"cow");
        Class<?> gender=read(cow,"getGender").getClass();
        set(cow,"setGender",gender,gender.getField("FEMALE").get(null));
        set(cow,"setOldTick",long.class,-1L);
        set(cow,"setBirthTick",long.class,now()-10000000);
        set(cow,"setProducedTick",long.class,now()-24000);
        set(cow,"setFamiliarity",float.class,0.3f);
        Runnable assign=()->job.assign(context,worker,cow.getUUID(),BARREL);
        reject("missing bucket",assign);
        var bucket=item("tfc:wooden_bucket");
        bucket.set(DataComponents.CUSTOM_NAME,Component.literal("F1-17"));
        chest().setItem(0,bucket);
        set(cow,"setGender",gender,gender.getField("MALE").get(null));
        reject("male",assign);
        set(cow,"setGender",gender,gender.getField("FEMALE").get(null));
        set(cow,"setBirthTick",long.class,now());
        reject("calf",assign);
        set(cow,"setBirthTick",long.class,now()-10000000);
        set(cow,"setFamiliarity",float.class,0.1f);
        reject("low trust",assign);
        set(cow,"setFamiliarity",float.class,0.3f);
        set(cow,"setProducedTick",long.class,now()-23999);
        require(cooldown(cow)==1,"one tick left");
        reject("23999",assign);
        set(cow,"setProducedTick",long.class,now()-24000);
        require(ready(cow),"24000");
        fill("minecraft:milk",tank().getTankCapacity(0));
        reject("full tank",assign);
        drain();
        fill("minecraft:water",1000);
        reject("water",assign);
        drain();
        var unloaded=BASE.offset(6,0,58);
        require(!level.hasChunkAt(unloaded),"negative fixture already loaded");
        reject("unloaded",()->job.assign(context,worker,cow.getUUID(),unloaded));
        require(!level.hasChunkAt(unloaded),"forced a chunk");
        assign.run();
        reject("same tick duplicate",assign);
        require(uses(cow)==0 && bucket(chest().getItem(0),false),"preflight side effects");
        wall(true);
    }

    private static void wall(boolean close) {
        for(int x=-2;x<=2;x++) for(int z=-2;z<=2;z++) if(Math.abs(x)==2 || Math.abs(z)==2)
            for(int y=0;y<3;y++)level.setBlock(COW.offset(x,y,z),(close?Blocks.STONE:Blocks.AIR).defaultBlockState(),3);
    }
    private static void fill(String id,int mb) {
        require(tank().fill(new FluidStack(BuiltInRegistries.FLUID.get(ResourceLocation.parse(id)),mb),EXECUTE)==mb,"fill "+id);
    }
    private static void drain() { tank().drain(Integer.MAX_VALUE,EXECUTE); require(tank().getFluidInTank(0).isEmpty(),"drain"); }

    private static int milkCalls, pours;
    private static void witness(PlayerInteractEvent event, String action) {
        var actor=event.getEntity();
        require(actor.isFakePlayer() && !actor.getUUID().equals(npc.getUUID())
                && actor.position().distanceToSqr(npc.position())<0.0001, "wrong adapter position");
        System.out.println("F1 event="+action+" adapter="+actor.getUUID()+" worker="+npc.getUUID()
                +" pos="+npc.position()+" distanceSquared="+npc.distanceToSqr(Vec3.atCenterOf(event.getPos())));
    }
    @SubscribeEvent public static void onCow(PlayerInteractEvent.EntityInteract event) {
        if(STEP==null || !started || cow!=event.getTarget())return;
        witness(event,"interactOn");
        if(++milkCalls==1) {
            event.setCanceled(true);
            System.out.println("F1 cancel first milking");
        }
    }
    @SubscribeEvent public static void onBarrel(PlayerInteractEvent.RightClickBlock event) {
        if(STEP==null || !started || !BARREL.equals(event.getPos()))return;
        witness(event,"useItemOn");
        if(++pours==1) {
            event.setCanceled(true);
            System.out.println("F1 cancel first pour");
        }
    }

    private static void trace(String label) {
        var obs=ResidentRoutineData.get(level).observation(job.worker());
        System.out.println("F1 "+label+" t="+level.getGameTime()+" tfc="+now()+" phase="+job.phase()+" npc="+npc.position()
                +" route="+(obs==null?"-":obs.state())+" uses="+uses(cow)+" cd="+cooldown(cow)
                +" slot="+chest().getItem(0).saveOptional(level.registryAccess())+" cargo="+job.cargo().saveOptional(level.registryAccess())
                +" fluid="+BuiltInRegistries.FLUID.getKey(tank().getFluidInTank(0).getFluid())+" tank="+tank().getFluidInTank(0).getAmount());
    }

    private static void start() throws Exception {
        job=DairyJob.get(level);
        calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        set(calendar,"setPlayersLoggedOn",boolean.class,true);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierF1"));
        owner.setPos(Vec3.atBottomCenterOf(CORE.north(3)));
        if (STEP.equals("milk")) seed();
        if (Wave3Post.ENABLED) Wave3Post.verify(owner,CORE);
        require(!job.quarantined() && job.phase()==switch(STEP){case "milk"->PICKUP; case "pour"->POUR; default->RETURN;},"entry "+job.phase());
        cow=level.getEntity(job.animal());
        npc=level.getEntity(job.worker());
        require(cow!=null && npc!=null,"live entities");
        System.out.println("F1 process="+ProcessHandle.current().pid()+" worker="+npc.getUUID()+" type="+npc.getType()
                +" cow="+cow.getUUID());
        last=npc.position();
        trace("entry");
        if (!STEP.equals("milk")) {
            require(uses(cow)==1 && cooldown(cow)>0 && chest().getItem(0).isEmpty(),"restart cow/slot");
            require(bucket(job.cargo(),STEP.equals("pour")),"restart cargo");
            require(STEP.equals("pour")?tank().getFluidInTank(0).isEmpty():poured(tank(),0),"restart tank");
        }
        require(level.players().isEmpty(),"empty server");
        level.players().add(owner);
        if (STEP.equals("pour")) fill("minecraft:water",1000);
        if (STEP.equals("return")) {
            // Simulate a replaced receiver before the first live binding in this JVM.
            var old=level.getBlockEntity(BARREL);
            var state=level.getBlockState(BARREL);
            withdrawn=tank().drain(1000,EXECUTE);
            require(withdrawn.getAmount()==1000,"withdraw actual milk");
            level.setBlock(BARREL,Blocks.AIR.defaultBlockState(),3);
            level.setBlock(BARREL,state,3);
            require(level.getBlockEntity(BARREL)!=old && tank().getFluidInTank(0).isEmpty(),"empty replacement");
        }
        started=true;
    }

    private static boolean observe() {
        require(level.getEntity(job.worker())==npc && level.getEntity(job.animal())==cow,"identity changed");
        var phase=job.phase();
        if (phase!=previous || tick%40==0) trace("observe");
        previous=phase;
        require(phase!=HELD,"ambiguous effect");
        if (npc.position().distanceTo(last)>0.01) walked++;
        last=npc.position();
        if (STEP.equals("milk")) {
            if (phase==MILK && !tested) {
                var obs=ResidentRoutineData.get(level).observation(job.worker());
                if (obs!=null && obs.state()==ResidentRoutinePolicy.State.UNREACHABLE) {
                    require(chest().getItem(0).isEmpty() && bucket(job.cargo(),false) && uses(cow)==0,"wall");
                    trace("wall rejected");
                    wall(false);
                    tested=true;
                }
            }
            if (phase!=POUR) {
                if(milkCalls==1) require(phase==MILK && uses(cow)==0 && bucket(job.cargo(),false),"cancelled milking");
                return false;
            }
            require(milkCalls==2,"milking event count");
            require(tested && npc.distanceToSqr(cow)<9 && uses(cow)==1 && cooldown(cow)>=23999
                    && bucket(job.cargo(),true) && tank().getFluidInTank(0).isEmpty(),"milk");
        } else if (STEP.equals("pour")) {
            if (++blocked<=45) {
                require(phase==POUR && bucket(job.cargo(),true) && tank().getFluidInTank(0).getAmount()==1000,"blocked pour");
                if(blocked==45){ trace("foreign liquid held"); drain(); level.players().remove(owner); }
                return false;
            }
            if(blocked==90){
                require(phase==POUR && tank().getFluidInTank(0).isEmpty(),"access");
                trace("owner absent");
                level.players().add(owner);
                SettlementPayroll.get(level).hold(CORE.asLong());
            }
            if(blocked==135){
                require(phase==POUR && bucket(job.cargo(),true) && ResidentRoutineData.get(level).observation(job.worker()).state()==ResidentRoutinePolicy.State.PAUSED,"payroll held");
                trace("settlement held");
                SettlementService.resolvePayroll(SettlementService.context(owner,CORE,Wave3Post.ENABLED));
                require(!SettlementPayroll.get(level).held(CORE.asLong()),"release test hold");
            }
            if(pours==1)require(phase==POUR && bucket(job.cargo(),true) && tank().getFluidInTank(0).isEmpty(),"cancelled pour");
            if(phase!=RETURN)return false;
            require(pours==2 && npc.distanceToSqr(Vec3.atCenterOf(BARREL))<=9 && bucket(job.cargo(),false)
                    && poured(tank(),0) && uses(cow)==1,"pour");
        } else {
            if(++blocked<=45) {
                require(phase==RETURN && bucket(job.cargo(),false) && chest().getItem(0).isEmpty()
                        && tank().getFluidInTank(0).isEmpty() && pours==0,"replay into replacement");
                if(blocked==45){
                    require(ResidentRoutineData.get(level).observation(job.worker()).state()==ResidentRoutinePolicy.State.PAUSED,"missing milk");
                    trace("empty replacement held");
                    require(tank().fill(withdrawn,EXECUTE)==1000,"restore exact withdrawn milk");
                    withdrawn=FluidStack.EMPTY;
                    chest().setItem(0,item("minecraft:stick"));
                }
                return false;
            }
            if(blocked<=90) {
                require(phase==RETURN && bucket(job.cargo(),false) && chest().getItem(0).is(net.minecraft.world.item.Items.STICK),"blocked return");
                if(blocked==90){ trace("occupied slot held"); chest().removeItemNoUpdate(0); }
                return false;
            }
            if(phase!=DONE)return false;
            var returned=chest().getItem(0);
            require(job.cargo().isEmpty() && bucket(returned,false) && "F1-17".equals(returned.getHoverName().getString())
                    && poured(tank(),0) && uses(cow)==1,"conservation");
            if(!tested) {
                reject("cooldown after return",()->job.assign(SettlementService.context(owner,CORE,false),npc.getUUID(),cow.getUUID(),BARREL));
                tested=true;
                blocked=100;
            }
            if(blocked<160)return false;
        }
        require(walked>=5,"movement");
        return true;
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if(STEP==null || tick<0)return;
        level=event.getServer().overworld();
        try {
            if(++tick==1) {
                level.setChunkForced(100,100,true);
                level.setChunkForced(101,100,true);
            }
            if(tick<(Wave3Post.ENABLED ? 90 : 40))return;
            if(!started)start();
            require(tick<800,"timeout");
            if(!observe())return;
            trace("PASS "+STEP+" movingTicks="+walked);
        } catch(Throwable failure) {
            System.out.println("F1 FAIL "+STEP+" "+failure);
            failure.printStackTrace();
        }
        tick=-1;
        level.players().remove(owner);
        event.getServer().halt(false);
    }
}
