package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.devtest.SupplyTest.*;

/** Disposable world, one employer and one cook at post I. No farmer, courier, delivery receipt or prepared soup. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KitchenK4Test {
    private static final UUID MEAL=new UUID(10,4), TICKET=new UUID(10,5);
    private static final String SOUP="tfc:food/vegetables_soup";
    private static final BlockPos POT=TARGET.north(4), HOUSE=TARGET.west(5), UNTITLED=TARGET.east(3);
    // Keep the 15 x 15 extension of post I free for the separate growth test.
    static final BlockPos TILL=BASE.offset(2,0,4);
    private static UUID cook;
    private static String mode, result="NOT_STARTED", info="";
    private static int clock, moved;
    private static Vec3 lastCook;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k4-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume","expired"}) cmd.then(Commands.literal(action).executes(c->{
            level=c.getSource().getServer().overworld();
            if (mode!=null || action.equals("start")!=SettlementRoster.get(level).towns().isEmpty()) {
                c.getSource().sendFailure(Component.literal("ASSERTFAIL K4 wrong world or second run"));
                return 0;
            }
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K4 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K4 "+result+" "+info),true);
            return 1;
        })));
    }

    private static void trace(String line) {
        info="tick="+clock+" "+line;
        System.out.println("FRONTIER K4 "+result+" "+info);
    }

    private static void refused(Runnable action) {
        try { action.run(); } catch (IllegalStateException | IllegalArgumentException expected) { return; }
        throw new AssertionError("expected refusal");
    }

    private static void setup() throws Exception {
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        near(FARM);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        context().core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(TILL,Blocks.CHEST.defaultBlockState(),3);
        chest(TILL).setItem(0,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(context(),TILL);
        bed(HOUSE);
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow();
        level.setBlock(POT,block.defaultBlockState(),3);
        var pot=level.getBlockEntity(POT);
        var tank=(IFluidHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        require(tank.fill(new FluidStack(Fluids.WATER,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"fill pot");
        near(TARGET);
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(context(),TARGET);
        level.setBlock(UNTITLED,Blocks.CHEST.defaultBlockState(),3);
        var c=context();
        var job=SettlementService.vacancy(c,"cook",HOUSE,POT);
        cook=SettlementService.invite(c,job.id());
        SettlementService.hire(c,cook);
        var pantry=chest(TARGET);
        pantry.setItem(0,item(FOOD));
        pantry.setItem(1,item("tfc:food/carrot").copyWithCount(2));
        pantry.setItem(2,item("tfc:wood/log/oak"));
        pantry.setItem(3,item("tfc:ceramic/bowl").copyWithCount(2));
        refused(()->KitchenJob.local(owner,CORE,MEAL,cook,UNTITLED));
        refused(()->KitchenJob.assign(owner,CORE,MEAL,cook,TARGET));
        var title=pantry.getPersistentData().getCompound("FrontierPrivate");
        title.putUUID("Contract",new UUID(10,1));
        refused(()->KitchenJob.local(owner,CORE,MEAL,cook,TARGET));
        title.remove("Contract");
        require(!KitchenReadiness.inspect(owner,CORE).ready() && !pantry.getPersistentData().contains("FrontierCourier")
                && pantry.countItem(item(FOOD).getItem())==1,"false service");
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        require(KitchenJob.local(owner,CORE,MEAL,cook,TARGET).phase().equals("PICKUP"),"local order");
        refused(()->KitchenJob.assign(owner,CORE,MEAL,cook,TARGET));
        trace("cook="+cook+" title=verified untitled=blocked reserved=blocked L1=required");
    }

    private static KitchenReadiness.Report read() {
        var before=chest(TARGET).saveCustomOnly(level.registryAccess());
        var balance=SettlementService.balance(context());
        var a=KitchenReadiness.inspect(owner,CORE);
        var b=KitchenReadiness.inspect(owner,CORE);
        require(a.equals(b) && before.equals(chest(TARGET).saveCustomOnly(level.registryAccess()))
                && balance==SettlementService.balance(context()),"report modified evidence");
        return a;
    }

    private static void door() {
        // Use the only neighbouring stand. Both halves are restored before the next level tick.
        var lower=Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.NORTH);
        for (var d:Direction.Plane.HORIZONTAL) for (int dy=0;dy<2;dy++)
            require(level.isEmptyBlock(TARGET.relative(d).above(dy)),"fixture aisle "+d);
        try {
            for (var d:Direction.Plane.HORIZONTAL) for (int dy=0;dy<2;dy++) {
                var state=d==Direction.SOUTH ? lower.setValue(DoorBlock.HALF,dy==0?DoubleBlockHalf.LOWER:DoubleBlockHalf.UPPER)
                        : Blocks.STONE.defaultBlockState();
                level.setBlock(TARGET.relative(d).above(dy),state,2);
            }
            var blocked=read();
            require(blocked.served() && blocked.fresh()==1 && !blocked.ready() && !blocked.route(),"closed door "+blocked);
            for (int dy=0;dy<2;dy++) {
                var p=TARGET.south().above(dy);
                level.setBlock(p,level.getBlockState(p).setValue(DoorBlock.OPEN,true),2);
            }
            var open=read();
            require(open.ready(),"open door "+open);
        } finally {
            for (var d:Direction.Plane.HORIZONTAL) for (int dy=0;dy<2;dy++)
                level.setBlock(TARGET.relative(d).above(dy),Blocks.AIR.defaultBlockState(),2);
        }
    }

    private static void sell() {
        require(moved>5 && chest(TARGET).countItem(item(SOUP).getItem())==2,"real cook");
        require(!read().ready() && Restaurant.open(owner,MEAL).available()==2,"open");
        var available=read();
        require(available.fresh()==2 && !available.served() && available.route(),"before sale "+available);
        refused(()->Restaurant.buy(owner,MEAL,TICKET));
        require(available.equals(read()),"refusal changed kitchen");
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        require("OK".equals(Restaurant.buy(owner,MEAL,TICKET))
                && owner.getInventory().countItem(item(SOUP).getItem())==1
                && owner.getInventory().countItem(item(SPUR).getItem())==0,"purchase");
    }

    private static void verify() {
        var report=read();
        require(report.ready() && report.served() && report.fresh()==1 && report.route()
                && MEAL.equals(report.meal()) && cook.equals(report.cook()) && TARGET.equals(report.store()),"bad report "+report);
        int dishes=owner.getInventory().countItem(item(SOUP).getItem());
        require("REPLAY".equals(Restaurant.buy(owner,MEAL,TICKET))
                && owner.getInventory().countItem(item(SOUP).getItem())==dishes
                && chest(TARGET).countItem(item(SOUP).getItem())==1 && chest(TARGET).countItem(item(SPUR).getItem())==6
                && context().town().residences().size()==1 && context().town().residence(cook)!=null
                && context().core().turnover()==0 && report.equals(read()),"replay or population "+report);
        door();
        require(read().equals(report),"restored route");
    }

    private static void expire() throws Exception {
        ItemStack dish=ItemStack.EMPTY;
        for (int i=0;i<27;i++) if (chest(TARGET).getItem(i).is(item(SOUP).getItem())) dish=chest(TARGET).getItem(i);
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability").getMethod("get",ItemStack.class).invoke(null,dish);
        var end=(long)Class.forName("net.dries007.tfc.common.component.food.IFood").getMethod("getRottenDate").invoke(food);
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var type=calendar.getClass();
        var now=(long)type.getMethod("getTicks").invoke(calendar);
        require(end>now && end-now<100000000L,"bad expiry");
        type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        type.getMethod("skipForwardBy",long.class).invoke(calendar,end-now+256L);
        StandCalendar.set(level,1200);
        var old=KitchenReadiness.inspect(owner,CORE);
        require(!old.ready() && old.served() && !old.food() && old.route(),"expired stock "+old);
        owner.getInventory().setItem(3,item(SPUR).copyWithCount(6));
        refused(()->Restaurant.buy(owner,MEAL,new UUID(10,7)));
        require(owner.getInventory().countItem(item(SPUR).getItem())==6
                && chest(TARGET).countItem(item(SPUR).getItem())==6 && chest(TARGET).countItem(item(SOUP).getItem())==1,
                "rotten sale");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            StandCalendar.set(level,1200);
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            if (mode.equals("start")) { setup(); return; }
            near(TARGET);
            cook=KitchenJob.status(owner,MEAL).cook();
        }
        if (mode.equals("start")) {
            var job=KitchenJob.status(owner,MEAL);
            var position=level.getEntity(cook).position();
            if (lastCook!=null && lastCook.distanceToSqr(position)>.0001) moved++;
            lastCook=position;
            require(!job.phase().equals("HELD"),"held "+job);
            if (clock%300==0) trace("cook="+job+" pos="+position+" day="+level.getDayTime());
            if (!job.phase().equals("DONE")) return;
            sell();
        }
        verify();
        if (mode.equals("expired")) expire();
        result=switch (mode) {case "start" -> "PASS"; case "resume" -> "RESUMED"; default -> "EXPIRED";};
        trace("meal="+MEAL+" buyer="+OWNER+" ticket="+TICKET+" cook="+cook+" post=I keepers=0 paid=6 sold=1"
                +" fresh="+(mode.equals("expired")?0:1)+" door=blocked/open replay=stable readOnly=true");
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<3500,"timeout "+info);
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
