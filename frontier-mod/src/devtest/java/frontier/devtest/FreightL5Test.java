package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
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
import static frontier.devtest.FreightL3Test.WORK;
import static frontier.devtest.FreightL4Test.WALL;
import static frontier.devtest.SupplyTest.*;

/** Disposable stand only. Use the actual L4 save and advance TFC time, never set the item's date. */
@EventBusSubscriber(modid="frontier_devtest")
public final class FreightL5Test {
    private static String mode, result="NOT_STARTED", stage="loading", info="";
    private static int clock, since, walking, rolling;
    private static long packed, expires, before, after;
    private static AbstractHorse horse;
    private static Entity cart;
    private static Vec3 axle, keeper;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-l5-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"spoil","return","walk"}) cmd.then(Commands.literal(action).executes(c->{
            level=c.getSource().getServer().overworld();
            if (mode!=null || action.equals("walk")!=SettlementRoster.get(level).towns().isEmpty()) {
                c.getSource().sendFailure(Component.literal("ASSERTFAIL L5 wrong world or repeated launch"));
                return 0;
            }
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER L5 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER L5 "+result+" "+info),true);
            return 1;
        })));
    }

    private static boolean foot() { return "walk".equals(mode); }
    private static Container inventory() { return (Container)cart; }
    private static void trace(String line) {
        info="stage="+stage+" tick="+clock+" "+line;
        System.out.println("FRONTIER L5 "+result+" "+info);
    }

    private static String evidence() {
        return "order="+ORDER+" worker="+worker+" farmer="+farmer
                +(foot()?" onFoot=true":" cart="+cart.getUUID()+" horse="+horse.getUUID()+" cartTicks="+rolling)
                +" keeperTicks="+walking+" packed="+packed+" tfcDate=-4 farmerBalance=3 receiver=0";
    }

    private static Object food(ItemStack stack) throws Exception {
        require(stack.getCount()==1 && stack.is(item(FOOD).getItem()),"missing cabbage "+stack);
        return Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                .getMethod("get",ItemStack.class).invoke(null,stack);
    }

    private static void rotten(ItemStack stack) throws Exception {
        var type=Class.forName("net.dries007.tfc.common.component.food.IFood");
        var actual=food(stack);
        var n=((CompoundTag)stack.save(level.registryAccess())).getCompound("components").getCompound("tfc:food");
        require((boolean)type.getMethod("isRotten").invoke(actual)
                && (long)type.getMethod("getCreationDate").invoke(actual)==-4 && n.getLong("creation_date")==-4,
                "TFC reported fresh "+n);
    }

    private static void expire(ItemStack stack) throws Exception {
        require(FreightL4Test.creation(stack)==packed,"fresh identity");
        expires=(long)Class.forName("net.dries007.tfc.common.component.food.IFood")
                .getMethod("getRottenDate").invoke(food(stack));
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var type=calendar.getClass();
        before=(long)type.getMethod("getTicks").invoke(calendar);
        require(expires>before && expires-before<100000000L,"bad expiry "+before+"/"+expires);
        // With the ordinary stand's frozen calendar skipForwardBy would leave playerTicks unchanged.
        type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        try {
            type.getMethod("skipForwardBy",long.class).invoke(calendar,expires-before+256L);
        } finally {
            StandCalendar.set(level,foot()?1200:6000);
        }
        after=(long)type.getMethod("getTicks").invoke(calendar);
        require(after>=expires,"no real calendar advance "+after);
        since=clock;
        stage="expired";
        trace("packed="+packed+" before="+before+" expires="+expires+" after="+after);
    }

    private static void replay(CourierJob.Phase expected) {
        var job=SupplyOrder.request(owner,CORE,ORDER,worker,TARGET,FOOD,1,3);
        require(job.phase()==expected && job.worker().equals(worker) && job.order().equals(ORDER)
                && job.source().equals(WORK) && job.receiver().equals(TARGET)
                && (foot() || FreightOrder.hitch(owner,ORDER,horse.getUUID(),cart.getUUID()).phase()==expected),
                "replay "+job);
        var market=FarmMarket.view(level,farmer);
        require(market.balance()==3 && market.revenue()==3 && market.free()==0
                && owner.getInventory().countItem(item(SPUR).getItem())==0
                && owner.getInventory().countItem(item(FOOD).getItem())==0,"payment "+market);
    }

    private static void reopen() throws Exception {
        var data=level.getBlockEntity(CORE).getPersistentData().getCompound(FreightL4Test.CHECKPOINT);
        require(data.getUUID("Order").equals(ORDER) && data.contains("Date",4),"wrong order");
        packed=data.getLong("Date");
        worker=data.getUUID("Worker");
        farmer=data.getUUID("Farmer");
        horse=(AbstractHorse)level.getEntity(data.getUUID("Horse"));
        cart=level.getEntity(data.getUUID("Cart"));
        require(horse!=null && cart!=null && level.getEntity(worker)!=null && level.getEntity(farmer)!=null
                && Math.abs(data.getDouble("CartX")-cart.getX())<.4 && Math.abs(data.getDouble("HorseX")-horse.getX())<.4
                && level.getBlockState(WALL).is(Blocks.STONE) && HorseTeam.attached(horse,cart),"missing team "+data);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(WORK);
        level.players().add(owner);
        StandCalendar.set(level,6000);
        replay(CARRYING);
        var actual=inventory().getItem(0);
        require(FreightL3Test.checkSeal(actual)==packed,"wrong seal");
        if (mode.equals("spoil")) {
            require(FreightL4Test.creation(actual)==packed,"already spoiled");
            stage="blocked";
        } else {
            rotten(actual);
            // Give the cart a clear route to prove the food check alone prevents delivery.
            for (int y=0;y<3;y++) {
                require(level.getBlockState(WALL.above(y)).is(Blocks.STONE),"missing barrier");
                require(level.setBlockAndUpdate(WALL.above(y),Blocks.AIR.defaultBlockState()),"clear road");
            }
            stage="expired";
        }
        axle=cart.position();
        since=clock;
    }

    private static void checkHeld(CourierJob.View job) throws Exception {
        var food=item(FOOD).getItem();
        require(chest(WORK).countItem(food)==0 && chest(TARGET).countItem(food)==0
                && CourierJob.pending(level,worker),"cargo reached a chest "+job);
        if (!foot()) {
            require(job.cargo().isEmpty() && inventory().countItem(food)==1
                    && FreightL3Test.checkSeal(inventory().getItem(0))==packed
                    && HorseTeam.attached(horse,cart),"cart cargo "+job);
        }
        if (stage.equals("expired") || stage.equals("returning")) {
            rotten(foot()?job.cargo():inventory().getItem(0));
            require(job.reason().contains("дата TFC "+packed),"lost original date "+job);
        }
    }

    private static void startReturn() {
        replay(CARRYING);
        require(CourierJob.cancel(owner,ORDER).phase()==RETURNING
                && CourierJob.cancel(owner,ORDER).phase()==RETURNING,"double cancel");
        replay(RETURNING);
        walking=rolling=0;
        stage="returning";
        trace(evidence()+" explicit=true");
    }

    private static void finish(CourierJob.View job) throws Exception {
        replay(CANCELLED);
        var stack=chest(WORK).getItem(0);
        rotten(stack);
        require(job.cargo().isEmpty() && !CourierJob.pending(level,worker) && job.reason().contains("возвращена")
                && job.reason().contains("дата TFC "+packed) && chest(TARGET).isEmpty()
                && chest(WORK).countItem(stack.getItem())==1 && !stack.has(DataComponents.CUSTOM_DATA)
                && walking>3,"return "+job+" "+evidence());
        if (!foot()) require(inventory().isEmpty() && !HorseTeam.attached(horse,cart)
                && !cart.getPersistentData().contains("FrontierHorseTeam") && !horse.getPersistentData().contains("FrontierHorseTeam")
                && rolling>10,"cart or harness "+evidence());
        result=foot()?"WALKED":"RETURNED";
        trace(evidence()+" source=1 inTransit=0 sealed=false phase=CANCELLED");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            if (foot()) { start(); stage="farm"; }
            else reopen();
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
            packed=FreightL4Test.buy();
            replay(RESERVED);
            stage="pickup";
            return;
        }
        var job=CourierJob.status(owner,ORDER);
        var pos=level.getEntity(worker).position();
        if (keeper!=null && keeper.distanceToSqr(pos)>.0001) walking++;
        keeper=pos;
        if (!foot()) {
            if (axle.distanceToSqr(cart.position())>.0001) rolling++;
            axle=cart.position();
        }
        if (clock%40==0) trace("job="+job+" keeper="+keeper+" cart="+axle);
        if (stage.equals("pickup") && job.phase()==RESERVED) return;
        if (stage.equals("returning") && job.phase()==CANCELLED) { finish(job); return; }
        require(job.phase()==(stage.equals("returning")?RETURNING:CARRYING),"unexpected phase "+job);
        checkHeld(job);
        switch (stage) {
            case "pickup" -> {
                if (pos.x-WORK.getX()<3) return;
                for (int i=0;i<27;i++) chest(TARGET).setItem(i,new ItemStack(Items.STONE,64));
                since=clock;
                stage="blocked";
            }
            case "blocked" -> {
                if (clock-since<25) return;
                require(job.reason().contains(foot()?"места":"полосу"),"missing delay "+job);
                replay(CARRYING);
                expire(foot()?job.cargo():inventory().getItem(0));
                if (foot()) chest(TARGET).clearContent();
            }
            case "expired" -> {
                if (clock-since<45) return;
                require(job.reason().contains("испортилась") && job.reason().contains("/frontier-courier cancel "+ORDER)
                        && chest(TARGET).isEmpty() && (foot() || rolling<4),"bad stop "+job+" "+evidence());
                replay(CARRYING);
                if (mode.equals("spoil")) {
                    result="SPOILED";
                    trace(evidence()+" source=0 cartLoad=1 before="+before+" expires="+expires+" after="+after+" "+job.reason());
                } else startReturn();
            }
            case "returning" -> { /* wait for physical return */ }
            default -> throw new AssertionError(stage);
        }
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<840,"timeout "+info);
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
