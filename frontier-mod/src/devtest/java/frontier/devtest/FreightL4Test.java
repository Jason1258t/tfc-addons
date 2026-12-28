package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.CourierJob.Phase.*;
import static frontier.devtest.SupplyTest.*;
import static frontier.devtest.FreightL3Test.DOCK;
import static frontier.devtest.FreightL3Test.WORK;

/** Branch two clean server restarts from the same blocked, paid trip. Never move or replace a saved actor. */
@EventBusSubscriber(modid="frontier_devtest")
public final class FreightL4Test {
    static final String CHECKPOINT="FrontierL4Test";
    static final BlockPos WALL=DOCK.east(9);
    private static String mode, result="NOT_STARTED", stage="loading", info="";
    private static AbstractHorse horse;
    private static Entity cart;
    private static Vec3 axle, lead, keeper;
    private static int clock, since, moving, pulling, walking;
    private static long date;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-l4-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","deliver","return"}) cmd.then(Commands.literal(action).executes(c->{
            level=c.getSource().getServer().overworld();
            if (mode!=null || action.equals("start")!=SettlementRoster.get(level).towns().isEmpty()) {
                c.getSource().sendFailure(Component.literal("ASSERTFAIL L4 wrong world or repeated launch"));
                return 0;
            }
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER L4 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER L4 "+result+" "+info),true);
            return 1;
        })));
    }

    private static boolean back() { return "return".equals(mode); }
    private static Container inventory() { return (Container)cart; }
    private static double distance() { return cart.getX()-DOCK.getX()-.5; }

    private static void trace(String line) {
        info="stage="+stage+" tick="+clock+" "+line;
        System.out.println("FRONTIER L4 "+result+" "+info);
    }

    private static String evidence() {
        return "order="+ORDER+" worker="+worker+" farmer="+farmer+" horse="+horse.getUUID()+" cart="+cart.getUUID()
                +" date="+date+" buyer=3->0 farmerBalance=3 cartX="+cart.getX()+" horseX="+horse.getX()
                +" cartTicks="+moving+" horseTicks="+pulling+" keeperTicks="+walking;
    }

    static long creation(ItemStack stack) {
        require(stack.getCount()==1 && stack.is(item(FOOD).getItem()),"expected one cabbage "+stack);
        var food=((CompoundTag)stack.save(level.registryAccess())).getCompound("components").getCompound("tfc:food");
        require(food.contains("creation_date",Tag.TAG_LONG) && food.getLong("creation_date")>=0,"missing TFC date "+food);
        return food.getLong("creation_date");
    }

    private static void replay(CourierJob.Phase expected) {
        var order=SupplyOrder.request(owner,CORE,ORDER,worker,TARGET,FOOD,1,3);
        require(order.phase()==expected && order.order().equals(ORDER) && order.worker().equals(worker)
                && order.source().equals(WORK) && order.receiver().equals(TARGET) && order.cargo().isEmpty()
                && FreightOrder.hitch(owner,ORDER,horse.getUUID(),cart.getUUID()).phase()==expected,"replay "+order);
        var market=FarmMarket.view(level,farmer);
        require(market.balance()==3 && market.free()==0 && market.revenue()==3
                && owner.getInventory().countItem(item(SPUR).getItem())==0
                && owner.getInventory().countItem(item(FOOD).getItem())==0,"payment "+market);
    }

    private static void noLunch() {
        require(ResidentRoutinePolicy.get().phase(level.getDayTime()).activity()==ResidentRoutinePolicy.Activity.FOOD
                && CourierJob.active(level,worker) && CourierJob.pending(level,worker),"trip suspended in food window");
        var before=PrivateEmployment.view(context(),worker);
        try {
            KeeperLunch.request(owner,new UUID(9,1),worker,new UUID(9,2));
            throw new AssertionError("lunch interrupted a delivery");
        } catch (IllegalArgumentException denied) {
            require(denied.getMessage().contains("завершите доставку"),"wrong lunch refusal "+denied);
        }
        require(before.equals(PrivateEmployment.view(context(),worker)),"wages changed");
    }

    private static void observe() {
        var person=level.getEntity(worker).position();
        if (axle!=null && axle.distanceToSqr(cart.position())>.0001) moving++;
        if (lead!=null && lead.distanceToSqr(horse.position())>.0001) pulling++;
        if (keeper!=null && keeper.distanceToSqr(person)>.0001) walking++;
        axle=cart.position();
        lead=horse.position();
        keeper=person;
    }

    private static void loaded(CourierJob.View job) {
        var food=item(FOOD).getItem();
        require(FreightL3Test.checkSeal(inventory().getItem(0))==date,"wrong packed date");
        require(job.cargo().isEmpty() && creation(inventory().getItem(0))==date && inventory().countItem(food)==1
                && chest(WORK).countItem(food)==0 && chest(TARGET).countItem(food)==0
                && HorseTeam.attached(horse,cart) && CourierJob.active(level,worker),"lost or duplicated cargo "+job);
    }

    static long buy() {
        FreightL3Test.hire();
        owner.setPos(1610.75,200,1605.75);
        long packed=creation(FreeFarmCounter.offer(owner,farmer).item());
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(3));
        require(owner.getInventory().countItem(item(SPUR).getItem())==3 && FarmMarket.view(level,farmer).balance()==0,
                "initial balances");
        require(SupplyOrder.request(owner,CORE,ORDER,worker,TARGET,FOOD,1,3).phase()==RESERVED
                && creation(chest(WORK).getItem(0))==packed
                && !chest(WORK).getItem(0).has(net.minecraft.core.component.DataComponents.CUSTOM_DATA),"sale");
        return packed;
    }

    private static void checkpoint() {
        var data=new CompoundTag();
        data.putUUID("Order",ORDER);
        data.putUUID("Worker",worker);
        data.putUUID("Farmer",farmer);
        data.putUUID("Horse",horse.getUUID());
        data.putUUID("Cart",cart.getUUID());
        data.putLong("Date",date);
        data.putDouble("CartX",cart.getX());
        data.putDouble("HorseX",horse.getX());
        var core=level.getBlockEntity(CORE);
        core.getPersistentData().put(CHECKPOINT,data);
        core.setChanged();
    }

    private static void reopen() {
        var data=level.getBlockEntity(CORE).getPersistentData().getCompound(CHECKPOINT);
        require(data.getUUID("Order").equals(ORDER) && data.contains("Date",Tag.TAG_LONG),"checkpoint");
        date=data.getLong("Date");
        worker=data.getUUID("Worker");
        farmer=data.getUUID("Farmer");
        horse=(AbstractHorse)level.getEntity(data.getUUID("Horse"));
        cart=level.getEntity(data.getUUID("Cart"));
        require(horse!=null && cart!=null && level.getEntity(worker)!=null && level.getEntity(farmer)!=null,
                "missing team "+data);
        require(Math.abs(data.getDouble("CartX")-cart.getX())<.4 && Math.abs(data.getDouble("HorseX")-horse.getX())<.4
                && level.getBlockState(WALL).is(Blocks.STONE) && HorseTeam.attached(horse,cart),"drift or hitch "+data);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(WORK);
        level.players().add(owner);
        StandCalendar.set(level,6000);
        replay(CARRYING);
        noLunch();
        loaded(CourierJob.status(owner,ORDER));
        observe();
        since=clock;
        stage="resume";
        trace(evidence()+" sameTeam=true wall=true source=0 cartLoad=1 receiver=0");
    }

    private static void wall(boolean close) {
        for (int y=0;y<3;y++) {
            var p=WALL.above(y);
            require(close ? level.isEmptyBlock(p) : level.getBlockState(p).is(Blocks.STONE),"unexpected road "+p);
            require(level.setBlockAndUpdate(p,(close?Blocks.STONE:Blocks.AIR).defaultBlockState()),"road "+p);
        }
    }

    private static int stonePerSlot;
    private static void decision() {
        var blocked=chest(back()?WORK:TARGET);
        require(blocked.isEmpty(),"destination not initially empty");
        var stone=new ItemStack(Items.STONE);
        stonePerSlot=Math.min(blocked.getMaxStackSize(),stone.getMaxStackSize());
        int slots=back()?1:blocked.getContainerSize();
        if (back()) {
            require(CourierJob.cancel(owner,ORDER).phase()==RETURNING
                    && CourierJob.cancel(owner,ORDER).phase()==RETURNING,"cancel twice");
        } else {
            wall(false);
        }
        for (int slot=0;slot<slots;slot++) blocked.setItem(slot,stone.copyWithCount(stonePerSlot));
        require(stonePerSlot>0 && blocked.countItem(Items.STONE)==slots*stonePerSlot,"fixture failed to fill slots");
        noLunch();
        replay(back()?RETURNING:CARRYING);
        since=clock;
        stage="occupied";
        trace("wall="+back()+" blockedSlot="+(back()?"source":"target")+" K3=blocked slots="+slots+" count="+stonePerSlot);
    }

    private static void finish(CourierJob.View job) {
        var end=back()?CANCELLED:DONE;
        var dest=chest(back()?WORK:TARGET);
        require(job.phase()==end && job.cargo().isEmpty() && !CourierJob.pending(level,worker),"unfinished "+job);
        replay(end);
        require(inventory().isEmpty() && chest(back()?TARGET:WORK).isEmpty()
                && dest.countItem(item(FOOD).getItem())==1 && creation(dest.getItem(0))==date
                && !dest.getItem(0).has(net.minecraft.core.component.DataComponents.CUSTOM_DATA)
                && !HorseTeam.attached(horse,cart) && !horse.getPersistentData().contains("FrontierHorseTeam")
                && !cart.getPersistentData().contains("FrontierHorseTeam"),"cargo or harness "+job);
        require((back()?Math.abs(distance())<.7:distance()>10) && walking>5 && moving>10 && pulling>10
                && level.getBlockState(WALL).is(Blocks.STONE)==back(),"motion "+evidence());
        result=back()?"RETURNED":"DELIVERED";
        trace(evidence()+" phase="+end+" wall="+back()+" K3=blocked occupiedWait=20 released=true "
                +(back()?"source=1 cartLoad=0 receiver=0":"source=0 cartLoad=0 receiver=1"));
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            if (mode.equals("start")) {
                start();
                stage="farm";
            } else reopen();
            return;
        }
        if (stage.equals("farm")) {
            if (context().town().independent(farmer)==null) return;
            chest(FARM).setItem(0,item(FOOD));
            stage="sale";
            return;
        }
        if (stage.equals("sale")) {
            var offer=FarmMarket.view(level,farmer);
            if (offer==null || offer.free()!=1) return;
            date=buy();
            stage="hitch";
            var rig=FreightL3Test.spawn();
            horse=rig.horse();
            cart=rig.cart();
            owner.setPos(1613.5,200,1609.5);
            replay(RESERVED);
            observe();
            stage="loading";
            trace(evidence());
            return;
        }
        var job=CourierJob.status(owner,ORDER);
        observe();
        if (clock%40==0) trace("job="+job+" horse="+lead+" cart="+axle+" keeper="+keeper);
        if (stage.equals("loading") && job.phase()==RESERVED) return;
        if (stage.equals("travel") && job.phase()!=(back()?RETURNING:CARRYING)) {
            finish(job);
            return;
        }
        loaded(job);
        switch (stage) {
            case "loading" -> {
                require(job.phase()==CARRYING && distance()<1,"loaded at dock");
                wall(true);
                StandCalendar.set(level,5500);
                noLunch();
                stage="obstacle";
                trace("wall placed after load, K3=blocked "+evidence());
            }
            case "obstacle" -> {
                if (!job.reason().contains("полосу")) return;
                require(distance()>3 && moving>10 && walking>5 && pulling>10,"stopped too early "+evidence());
                since=clock;
                stage="blocked";
            }
            case "blocked", "resume" -> {
                require(job.phase()==CARRYING && job.reason().contains("полосу")
                        && level.getBlockState(WALL).is(Blocks.STONE) && distance()>3 && distance()<6,"wall "+job);
                if (clock-since<20) return;
                if (stage.equals("resume")) { decision(); return; }
                replay(CARRYING);
                checkpoint();
                result="LOADED";
                trace(evidence()+" wall=true K3=blocked source=0 cartLoad=1 receiver=0");
            }
            case "occupied" -> {
                require(job.phase()==(back()?RETURNING:CARRYING) && job.reason().contains("места")
                        && distance()>3 && distance()<6,"occupied "+job);
                if (clock-since<20) return;
                var blocked=chest(back()?WORK:TARGET);
                for (int i=0;i<blocked.getContainerSize();i++) {
                    var stack=blocked.getItem(i);
                    require(back() && i>0 ? stack.isEmpty() : stack.is(Items.STONE) && stack.getCount()==stonePerSlot,
                            "occupied slot was overwritten "+i+" "+stack);
                }
                blocked.clearContent();
                moving=pulling=walking=0;
                stage="travel";
            }
            case "travel" -> { /* wait for genuine unloading */ }
            default -> throw new AssertionError(stage);
        }
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<720,"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            trace(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
