package frontier.devtest;

import frontier.*;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Two real server processes. Only test actors, the plot and the crop maturity are prepared here. */
@EventBusSubscriber(modid="frontier_devtest")
public final class SupplyTest {
    private static final String STEP=System.getProperty("frontier.wave5");
    static final UUID OWNER=new UUID(5,1), FIELD=new UUID(5,2), ORDER=new UUID(5,3);
    static final BlockPos BASE=new BlockPos(1600,200,1600), CORE=BASE.offset(6,1,11),
            FARM=BASE.offset(7,0,4), CITY=BASE.offset(12,0,11), HOME=BASE.offset(2,0,4),
            BED=BASE.offset(12,0,2), SOURCE=BASE.offset(14,0,11), CASH=BASE.offset(15,0,6),
            TARGET=BASE.offset(25,0,7), SOIL=BASE.offset(19,-1,4);
    static final String SEED="tfc:seeds/cabbage", FOOD="tfc:food/cabbage", SPUR="numismatics:spur";
    static ServerLevel level;
    static ServerPlayer owner;
    static int ticks, phase, wait, walked, fieldSteps;
    static UUID farmer,worker;
    static ItemStack cargo;
    static String last="";
    static Vec3 previous;
    static boolean resumed;

    static void trace(String line) { System.out.println((STEP==null?"Wave6 ":"Wave5 ")+line+" tick="+ticks); }
    static void require(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
    static SettlementService.Context context() { return SettlementService.context(owner,CORE,true); }
    static ChestBlockEntity chest(BlockPos p) { return (ChestBlockEntity)level.getBlockEntity(p); }
    static ItemStack item(String name) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(name)).orElseThrow());
    }
    static void near(BlockPos pos) { owner.setPos(Vec3.atBottomCenterOf(pos.south(2))); }
    static void placeBed(ServerLevel level,BlockPos pos) {
        var b=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(pos,b.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(pos.east(),b.setValue(BedBlock.PART,BedPart.HEAD),2);
    }
    static void bed(BlockPos pos) {
        placeBed(level,pos);
        SettlementService.registerHome(context(),pos);
    }
    static void plot(BlockPos soilPos) throws Exception {
        var soil=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
        // TFC soil can collapse into the void under a one-block test platform after planting.
        for (var p:BlockPos.betweenClosed(soilPos.offset(-2,-1,-2),soilPos.offset(2,-1,2)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        level.setBlock(soilPos,soil.defaultBlockState(),3);
        var moisture=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock")
                .getMethod("getInstantHydration",Level.class,BlockPos.class);
        int h=(int)moisture.invoke(null,level,soilPos);
        if (h<10) {
            var water=soilPos.south(2);
            level.setBlock(water.below(),Blocks.STONE.defaultBlockState(),3);
            level.setBlock(water,Blocks.WATER.defaultBlockState(),3);
            h=(int)moisture.invoke(null,level,soilPos);
        }
        var climate=Class.forName("net.dries007.tfc.util.climate.Climate");
        float t=(float)climate.getMethod("getInstantTemperature",Level.class,BlockPos.class)
                .invoke(null,level,soilPos.above());
        trace("plot moisture="+h+" temperature="+t);
    }

    static void start() throws Exception { start(true); }

    static void start(boolean explicitRate) throws Exception {
        StandCalendar.set(level,STEP==null?1200:3000);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        level.players().add(owner);
        if ("delivery".equals(STEP) || "serve".equals(System.getProperty("frontier.wave6"))) {
            for (var p:context().town().residences()) {
                if (p.form()==SettlementResidency.Form.PRIVATE) worker=p.npc();
                if (p.form()==SettlementResidency.Form.INDEPENDENT) farmer=p.npc();
            }
            require(farmer!=null && worker!=null,"missing resident");
            near(SOURCE);
            return;
        }
        for (var p:BlockPos.betweenClosed(BASE.below(),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        Territory.get(level).found(context().town().id(),BASE,BASE.offset(31,0,15));
        bed(HOME);
        bed(BED);
        level.setBlock(CITY,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(FARM,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(TARGET,Blocks.CHEST.defaultBlockState(),3);
        SettlementService.bindTreasury(context(),CITY);
        if (explicitRate) FreeFarmCounter.rate(owner,CORE,1000);
        farmer=SettlementService.approveFarm(context(),HOME,FARM);
        trace("consent farmer="+farmer+" city=0");
    }

    // Only the test advances the planted TFC crop to maturity. No replacement or injected harvest.
    static void mature(BlockPos p) throws Exception {
        var state=level.getBlockState(p);
        var be=level.getBlockEntity(p);
        require(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("tfc:crop/cabbage")
                && (STEP==null || chest(FARM).countItem(item(SEED).getItem())==0),"actual sowing "+level.getBlockState(SOIL)+" crop="+state);
        var type=Class.forName("net.dries007.tfc.common.blockentities.CropBlockEntity");
        type.getMethod("setGrowth",float.class).invoke(be,1f);
        type.getMethod("setYield",float.class).invoke(be,1f);
        be.setChanged();
        var crop=Class.forName("net.dries007.tfc.common.blocks.crop.CropBlock");
        var age=(IntegerProperty)crop.getMethod("getAgeProperty").invoke(state.getBlock());
        level.setBlockAndUpdate(p,state.setValue(age,(int)crop.getMethod("getMaxAge").invoke(state.getBlock())));
        require(level.getBlockEntity(p)==be,"same crop");
        trace("maturity fixture sameBE=true crop=cabbage seedConsumed=1 growth=1 yield=1 pos="+p);
    }

    static void hireKeeper(int spurs) {
        for (var p:new BlockPos[]{SOURCE,CASH}) {
            near(p);
            int slot=owner.getInventory().selected;
            owner.getInventory().selected=7;
            owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
            PrivateEmployment.placeChest(context(),p);
            owner.getInventory().selected=slot;
        }
        near(SOURCE);
        worker=PrivateEmployment.sign(context(),BED,SOURCE,CASH);
        require(PrivateEmployment.canWork(level,worker,OWNER),"private contract");
        chest(CASH).setItem(0,item(SPUR).copyWithCount(spurs));
    }

    private static void payAndLoad() {
        var v=FarmMarket.view(level,farmer);
        var quote=FreeFarmCounter.offer(owner,farmer);
        require(v.stock().is(item(FOOD).getItem()) && quote.available()==1 && quote.price()==3,"real offer");
        cargo=quote.item().copy();
        require(!cargo.getComponentsPatch().isEmpty(),"missing TFC date");
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(3));
        var receipt=UUID.randomUUID();
        var buy=FreeFarmCounter.buy(owner,farmer,quote.lot(),1,receipt);
        var repeat=FreeFarmCounter.buy(owner,farmer,quote.lot(),1,receipt);
        require(buy.status().equals("OK") && repeat.status().equals("REPLAY")
                && buy.receipt().equals(repeat.receipt()) && FarmMarket.view(level,farmer).balance()==3
                && owner.getInventory().countItem(item(SPUR).getItem())==0,"paid once "+buy+" "+repeat);
        require(owner.getInventory().countItem(cargo.getItem())==1,"one purchase");
        trace("sale farmer="+farmer+" stock=0 income=3 replay=REPLAY item="+cargo.save(level.registryAccess()));
        hireKeeper(1);
        // Simulate the purchaser putting only the stack they actually received into their warehouse.
        int slot=owner.getInventory().findSlotMatchingItem(cargo);
        require(slot>=0 && chest(SOURCE).isEmpty(),"received stack");
        chest(SOURCE).setItem(0,owner.getInventory().removeItem(slot,1));
        require(ItemStack.matches(cargo,chest(SOURCE).getItem(0))
                && owner.getInventory().countItem(cargo.getItem())==0,"warehouse deposit");
        var job=CourierJob.assign(owner,CORE,ORDER,worker,TARGET,1);
        require(job.phase()==CourierJob.Phase.RESERVED,"reservation "+job);
        trace("reserved worker="+worker+" order="+ORDER+" city=0 private=1");
        previous=null;
    }

    private static boolean pickup() throws Exception {
        if (phase==0) {
            if (context().town().independent(farmer)==null) return false;
            plot(SOIL);
            chest(FARM).setItem(1,item(SEED));
            FieldWork.assignForMarket(owner,CORE,farmer,SOIL,FIELD);
            phase=1;
            return false;
        }
        if (phase<=2) {
            var f=FieldWork.view(level,farmer);
            if (!last.equals(f.phase()) || ticks%240==0) {
                trace("field "+f+" soil="+level.getBlockState(SOIL)+" crop="+level.getBlockState(SOIL.above()));
                if (f.phase().equals("HELD") || f.phase().equals("PICKUP"))
                    for (var drop:level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                            new net.minecraft.world.phys.AABB(SOIL).inflate(4)))
                        trace("drop "+drop.getUUID()+" "+drop.getItem().save(level.registryAccess()));
                if (f.phase().equals("DONE"))
                    trace("store "+chest(FARM).saveCustomOnly(level.registryAccess()));
                last=f.phase();
            }
            var current=level.getEntity(farmer).position();
            if (previous!=null && previous.distanceToSqr(current)>0.0001) fieldSteps++;
            previous=current;
            require(!f.phase().equals("HELD"),"field held "+f);
            if (phase==1 && f.phase().equals("GROW") && ++wait>=22) {
                mature(SOIL.above());
                phase=2;
            }
            if (f.phase().equals("DONE")) {
                require(phase==2 && fieldSteps>10 && f.food()>0 && chest(FARM).getItem(1).is(item(SEED).getItem()),
                        "harvest "+f);
                var offer=FarmMarket.view(level,farmer);
                if (offer==null) return false;
                require(chest(FARM).countItem(item(FOOD).getItem())+offer.free()==f.food(),"crop balance");
                trace("harvest farmer="+farmer+" motion="+fieldSteps+" food="+f.food()+" offered="+offer.free());
                payAndLoad();
                phase=3;
            }
            return false;
        }
        var job=CourierJob.status(owner,ORDER);
        if (job.phase()!=CourierJob.Phase.CARRYING) {
            require(job.phase()==CourierJob.Phase.RESERVED,"pickup "+job);
            return false;
        }
        require(ItemStack.matches(job.cargo(),cargo) && chest(SOURCE).isEmpty() && chest(TARGET).isEmpty(),
                "one item in transit");
        try {
            PrivateEmployment.dismiss(context(),worker);
            throw new AssertionError("dismissal with cargo");
        } catch (IllegalArgumentException | IllegalStateException expected) {
            require(PrivateEmployment.canWork(level,worker,OWNER),"dismissal damaged contract");
        }
        trace("PASS pickup worker="+worker+" order="+ORDER+" source=0 destination=0 dismiss=blocked cargo="+job.cargo().save(level.registryAccess()));
        return true;
    }

    private static boolean delivery() {
        var c=context();
        var job=CourierJob.status(owner,ORDER);
        var wages=PrivateEmployment.view(c,worker);
        if (!resumed) {
            require(FieldWork.view(level,farmer).phase().equals("DONE") && FarmMarket.view(level,farmer).balance()==3
                    && chest(FARM).getItem(1).is(item(SEED).getItem()),"farm after restart");
            require(job.phase()==CourierJob.Phase.CARRYING && job.worker().equals(worker)
                    && job.cargo().is(item(FOOD).getItem()) && job.cargo().getCount()==1,"cargo lost "+job);
            cargo=job.cargo().copy();
            require(chest(SOURCE).isEmpty() && chest(TARGET).isEmpty() && wages.paid()==0 && wages.owed()==0
                    && chest(CASH).countItem(item(SPUR).getItem())==1,"inventories on load "+wages);
            require(CourierJob.assign(owner,CORE,ORDER,worker,TARGET,1).phase()==job.phase(),"order replay");
            trace("resumed worker="+worker+" order="+ORDER+" cargo="+cargo.save(level.registryAccess()));
            resumed=true;
        }
        require(SettlementPayroll.get(level).account(worker)==null && SettlementPayroll.get(level).account(farmer)==null
                && SettlementService.balance(c)==0 && c.town().residents().isEmpty(),"municipal leak");
        if (phase==0) {
            var current=level.getEntity(worker).position();
            if (previous!=null && previous.distanceToSqr(current)>0.0001) walked++;
            previous=current;
            if (job.phase()!=CourierJob.Phase.DONE) {
                if (ticks%180==0) trace("travel "+job+" pos="+current+" wages="+wages);
                require(job.phase()==CourierJob.Phase.CARRYING && ItemStack.matches(cargo,job.cargo()),"motion "+job);
                return false;
            }
            require(job.cargo().isEmpty() && chest(SOURCE).isEmpty() && walked>5
                    && ItemStack.matches(cargo,chest(TARGET).getItem(0)),"delivery motion="+walked+" "+job);
            require(CourierJob.assign(owner,CORE,ORDER,worker,TARGET,1).phase()==CourierJob.Phase.DONE
                    && chest(TARGET).countItem(cargo.getItem())==1,"duplicate delivery");
            trace("delivered worker="+worker+" motion="+walked+" item="+cargo.save(level.registryAccess()));
            phase=1;
        }
        if (phase==1 && wages.paid()==1 && wages.owed()==0) {
            require(chest(CASH).isEmpty() && wages.balance()==1,"private payment");
            trace("pay private=0 worker=1 owed=0 city=0");
            phase=2;
        }
        if (phase==2 && wages.owed()==1) {
            require(!PrivateEmployment.canWork(level,worker,OWNER) && wages.paid()==1,"unpaid pause");
            trace("debt private=0 worker=1 owed=1 city=0");
            PrivateEmployment.dismiss(c,worker);
            phase=3;
        }
        if (phase!=3 || c.town().residence(worker)!=null) return false;
        require(c.town().freeHome(BED.east().asLong()) && PrivateEmployment.view(c,worker).owed()==1,"former employee");
        chest(CASH).setItem(0,item(SPUR).copyWithCount(2));
        var paid=PrivateEmployment.repay(c,worker);
        var replay=PrivateEmployment.repay(c,worker);
        require(paid.equals(replay) && paid.paid()==2 && paid.balance()==2 && paid.owed()==0
                && chest(CASH).countItem(item(SPUR).getItem())==1 && SettlementService.balance(c)==0
                && !PrivateEmployment.canWork(level,worker,OWNER) && ItemStack.matches(cargo,chest(TARGET).getItem(0)),
                "repayment "+paid);
        trace("PASS delivery worker="+worker+" order="+ORDER+" farmer="+farmer
                +" source=0 destination=1 retired=true private=1 workerBalance=2 owed=0 city=0");
        return true;
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (STEP==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            }
            if (ticks<90) return;
            if (ticks==90) start();
            boolean seed=STEP.equals("pickup");
            require(ticks<(seed?2600:1500),"timeout phase="+phase);
            if (!(seed?pickup():delivery())) return;
        } catch(Throwable failure) {
            trace("FAIL "+STEP+" phase="+phase+" "+failure);
            failure.printStackTrace();
        }
        ticks=-1;
        level.players().remove(owner);
        event.getServer().halt(false);
    }
}
