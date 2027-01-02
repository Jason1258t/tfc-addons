package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.Mob;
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

/** Disposable world on K4's plot. One prepaid worker, one ticket, one bowl and a real second portion in the pot. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MunicipalK8Test {
    private static final UUID MEAL=new UUID(13,80), CANCEL=new UUID(13,81), AGAIN=new UUID(13,82);
    private static final String SOUP="tfc:food/vegetables_soup",BOWL="tfc:ceramic/bowl",CARROT="tfc:food/carrot";
    private static final BlockPos POT=TARGET.north(4), HOUSE=TARGET.west(5), TILL=KitchenK4Test.TILL;
    private static final BlockPos WORK=BASE.offset(12,0,6);
    private static UUID cook;
    private static Vec3 previousWorker;
    private static double distance;
    private static int eating;
    private static boolean paid;
    private static String mode, result="NOT_STARTED", info="";
    private static int clock,motion;
    private static Vec3 previousCook;
    private static boolean boiling;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k8-test").requires(src->src.hasPermission(4));
        for (String action:new String[]{"start","resume","expired"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()!=action.equals("start")) return 0;
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K8 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K8 "+result+" "+info),true);
            return 1;
        })));
    }

    private static void log(String line) {
        info="tick="+clock+" "+line;
        System.out.println("FRONTIER K8 "+result+" "+info);
    }

    private static void refuse(Runnable action) {
        try { action.run(); } catch (IllegalStateException|IllegalArgumentException expected) { return; }
        throw new AssertionError("expected refusal");
    }


    private static MunicipalLunch.View order(UUID id) {
        return MunicipalLunch.order(owner,CORE,id,worker,cook,TARGET,6);
    }

    static UUID setup() throws Exception {
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        near(FARM);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        context().core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(TILL,Blocks.CHEST.defaultBlockState(),3);
        chest(TILL).setItem(0,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(context(),TILL);
        chest(TILL).setItem(1,item(SPUR).copyWithCount(64));
        bed(BED);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        var artisan=SettlementService.vacancy(context(),"artisan",BED,WORK);
        worker=SettlementService.invite(context(),artisan.id());
        SettlementService.hire(context(),worker);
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
        var c=context();
        var job=SettlementService.vacancy(c,"cook",HOUSE,POT);
        cook=SettlementService.invite(c,job.id());
        SettlementService.hire(c,cook);

        var pantry=chest(TARGET);
        pantry.setItem(0,item(FOOD));
        pantry.setItem(1,item(CARROT).copyWithCount(2));
        pantry.setItem(2,item("tfc:wood/log/oak"));
        pantry.setItem(3,item(BOWL));
        return cook;
    }

    private static void place() throws Exception {
        var c=context();
        var before=chest(TARGET).saveCustomOnly(level.registryAccess());
        refuse(()->order(MEAL));
        refuse(()->KitchenJob.status(owner,MEAL));
        require(MunicipalLunch.wallet(owner,worker).balance()==0 && !MunicipalLunch.pending(level,worker)
                && SettlementService.balance(c)==128,"unfunded worker");
        MunicipalAdvance.issue(c,worker,6);
        require(MunicipalLunch.wallet(owner,worker).balance()==6 && SettlementService.balance(c)==122,"advance");
        refuse(()->MunicipalAdvance.issue(c,worker,6));
        refuse(()->MunicipalLunch.order(owner,CORE,MEAL,worker,cook,TARGET,12));
        refuse(()->MunicipalLunch.order(owner,CORE,MEAL,cook,cook,TARGET,6));
        var other=FakePlayerFactory.get(level,new GameProfile(new UUID(13,83),"OtherBoss"));
        other.setPos(owner.position());
        refuse(()->MunicipalLunch.order(other,CORE,MEAL,worker,cook,TARGET,6));
        require(before.equals(chest(TARGET).saveCustomOnly(level.registryAccess())),"refusal took stock");
        require(order(CANCEL).phase().equals("PICKUP"),"cancel setup");
        var cancelled=MunicipalLunch.cancel(owner,worker,CANCEL);
        require(cancelled.phase().equals("CANCELLED") && cancelled.equals(order(CANCEL))
                && cancelled.equals(MunicipalLunch.cancel(owner,worker,CANCEL)) && cancelled.wallet().balance()==6
                && !MunicipalLunch.pending(level,worker) && chest(TARGET).countItem(item(BOWL).getItem())==1,"cancelled");
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        var v=order(MEAL);
        require(v.phase().equals("PICKUP") && v.equals(order(MEAL)) && v.wallet().balance()==6
                && MunicipalLunch.pending(level,worker),"start "+v);
        refuse(()->order(AGAIN));
        refuse(()->SettlementService.dismiss(c,worker));
        refuse(()->MunicipalLunch.order(owner,CORE,MEAL,worker,cook,TARGET.east(),6));
        log("refused=unfunded,owner,price,cook,duplicate,wrong-store cancelled=true advance=6 ticket="+v);
    }

    private static void check(boolean done) throws Exception {
        var v=MunicipalLunch.status(owner,worker,MEAL);
        var reservation=Supper.status(owner,MEAL);
        var menu=Restaurant.menu(owner,MEAL);
        var pantry=chest(TARGET);
        int sold=done?1:0;
        require(v.phase().equals(done?"DONE":"WAITING") && v.equals(order(MEAL))
                && v.receipt().equals(reservation.first()) && reservation.second()==null
                && reservation.prepared()==1 && reservation.sold()==sold && menu.sold()==sold
                && menu.returned()==sold && MunicipalLunch.pending(level,worker)!=done,"worker ticket "+v+" "+reservation);
        require(v.wallet().equals(new MunicipalLunch.Wallet(6,0,0,6*sold,0)) && v.wallet().balance()==6-6*sold
                && SettlementPayroll.get(level).paidTotal(CORE.asLong())==6 && SettlementService.balance(context())==122
                && owner.getInventory().countItem(item(SPUR).getItem())==0 && pantry.countItem(item(SPUR).getItem())==6*sold
                && pantry.countItem(item(SOUP).getItem())==1-sold && pantry.countItem(item(BOWL).getItem())==sold
                && pantry.countItem(item("tfc:wood/log/oak").getItem())==0,"money, bowls or stock "+menu);
        require("FRESH".equals(Supper.remainder(owner,MEAL)),"missing fresh pot portion");
        PotReserveF8.check(level,POT,TARGET);
        refuse(()->Supper.collect(owner,MEAL,1,6));
        refuse(()->Restaurant.buy(owner,MEAL,v.receipt()));
        refuse(()->MunicipalLunch.request(owner,MEAL,worker,v.receipt()));
        refuse(()->MunicipalLunch.cancel(owner,worker,MEAL));
        require(v.equals(order(MEAL)) && menu.equals(Restaurant.menu(owner,MEAL)),"replay changed stock");
    }

    private static void expire() throws Exception {
        var pantry=chest(TARGET);
        int slot=-1;
        for (int i=0;i<27;i++) if (pantry.getItem(i).is(item(SOUP).getItem())) slot=i;
        require(slot>=0,"remaining serving");
        var dish=pantry.getItem(slot);
        var food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability").getMethod("get",ItemStack.class).invoke(null,dish);
        var end=(long)Class.forName("net.dries007.tfc.common.component.food.IFood").getMethod("getRottenDate").invoke(food);
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        var type=calendar.getClass();
        var now=(long)type.getMethod("getTicks").invoke(calendar);
        require(end>now && end-now<100000000L,"bad expiry");
        type.getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        type.getMethod("skipForwardBy",long.class).invoke(calendar,end-now+256L);

        require(Supper.discardable(owner,MEAL,1) && Restaurant.menu(owner,MEAL).available()==0,"natural spoilage");
        var cancelled=MunicipalLunch.cancel(owner,worker,MEAL);
        require(cancelled.phase().equals("CANCELLED") && cancelled.equals(MunicipalLunch.cancel(owner,worker,MEAL))
                && cancelled.equals(order(MEAL)) && cancelled.wallet().balance()==6 && !MunicipalLunch.pending(level,worker)
                && Supper.status(owner,MEAL).discarded()==1 && Supper.status(owner,MEAL).sold()==0
                && SettlementService.balance(context())==122 && pantry.getItem(slot)==dish
                && pantry.countItem(item(SPUR).getItem())==0,"spoiled ticket charged");
        result="EXPIRED";
        log("rotten=1 cancelled=true sold=0 wallet=6 treasury=122 till=0");
    }

    private static void load() throws Exception {
        near(TARGET);
        var town=context().town();
        for (var r:town.residents())
            if (town.vacancy(r.vacancy()).work()==WORK.asLong()) worker=r.npc();
        cook=KitchenJob.status(owner,MEAL).cook();
        check(false);
        log("reloaded worker="+worker+" wallet=6 pot=FRESH sold=0");
        if (mode.equals("expired")) { expire(); return; }
        previousWorker=level.getEntity(worker).position();
        StandCalendar.set(level,5500);
        require(order(MEAL).phase().equals("WALKING"),"break did not start");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            if (mode.equals("start")) {
                StandCalendar.set(level,1200);
                setup();
            } else load();
            return;
        }
        if (mode.equals("start")) {
            if (clock<155) return;
            if (clock==155) { place(); return; }
            var state=KitchenJob.status(owner,MEAL);
            if (clock%300==0) log("cooking="+state+" day="+level.getDayTime());
            if (state.phase().equals("COOK")) boiling=true;
            var pos=level.getEntity(cook).position();
            if (previousCook!=null && previousCook.distanceToSqr(pos)>.0001) motion++;
            previousCook=pos;
            require(!state.phase().equals("HELD"),"held "+state);
            if (!state.phase().equals("DONE")) return;
            require(boiling && motion>5,"no active cooking");
            StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
            check(false);
            result="WAITING";
            log("worker="+worker+" cookSteps="+motion+" tickets=1 wallet=6 sold=0 till=0 soup=1 pot=FRESH");
            return;
        }
        var mob=(Mob)level.getEntity(worker);
        var v=MunicipalLunch.status(owner,worker,MEAL);
        if (clock%80==0) log("ticket="+v+" npc="+mob.position()+" hand="+mob.getMainHandItem());
        if (!paid) distance+=previousWorker.distanceTo(mob.position());
        previousWorker=mob.position();
        if (v.phase().equals("WALKING")) {
            require(v.wallet().balance()==6 && chest(TARGET).countItem(item(SPUR).getItem())==0,"early debit");
            return;
        }
        if (v.phase().equals("PAID") && !paid) {
            require(distance>.2 && v.wallet().balance()==0 && chest(TARGET).countItem(item(SPUR).getItem())==6
                    && Restaurant.menu(owner,MEAL).returned()==0,"no walk or invalid payment "+v);
            paid=true;
        }
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
        if (!v.phase().equals("DONE")) return;
        require(paid && eating>0 && mob.getMainHandItem().isEmpty(),"missing consumption");
        check(true);
        refuse(()->order(AGAIN));
        result="RESUMED";
        log("worker="+worker+" ticket="+v.receipt()+" walk="+distance+" eatingTicks="+eating
                +" sold=1 wallet=0 treasury=122 till=6 bowls=1 pot=FRESH replay=stable");
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("start")?3500:530),"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            log(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
