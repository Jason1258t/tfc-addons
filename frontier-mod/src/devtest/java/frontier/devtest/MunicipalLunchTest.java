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
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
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

/** Disposable branch off T7's approved survey. Save a paid dish, then resume in another JVM. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MunicipalLunchTest {
    private static final UUID MEAL=new UUID(12,5), TICKET=new UUID(12,6);
    private static final BlockPos STORE=BASE.offset(23,0,9), POT=STORE.north(4), HOUSE=STORE.west(5);
    private static final String BOWL="tfc:ceramic/bowl", SOUP="tfc:food/vegetables_soup";
    private static UUID cook;
    private static String mode, result="NOT_STARTED", info="";
    private static int clock,eating;
    private static Vec3 from;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k5-test").requires(src->src.hasPermission(2));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=action;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K5 "+mode),true);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K5 "+result+" "+info),true);
            return 1;
        })));
    }

    private static void log(String line) {
        info="tick="+clock+" "+line;
        System.out.println("FRONTIER K5 "+result+" "+info);
    }

    private static void refuse(Runnable action) {
        try { action.run(); } catch (IllegalStateException | IllegalArgumentException expected) { return; }
        throw new AssertionError("expected refusal");
    }

    private static MunicipalLunch.View ticket() {
        return MunicipalLunch.request(owner,MEAL,worker,TICKET);
    }

    private static void load() {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(STORE);
        level.players().add(owner);
        var c=context();
        worker=LandDevelopment.list(c).stream().filter(j->j.phase().equals("APPROVED")).findFirst().orElseThrow().worker();
        require(Territory.get(level).earnings(c.town().id(),worker)==4 && level.getEntity(worker) instanceof Mob,"survey worker");
        var stranger=FakePlayerFactory.get(level,new GameProfile(new UUID(12,1),"OtherBoss"));
        stranger.setPos(owner.position());
        refuse(()->MunicipalLunch.wallet(stranger,worker));
        if (mode.equals("resume")) {
            cook=KitchenJob.status(owner,MEAL).cook();
            check(false);
            log("reloaded PAID worker="+worker);
            return;
        }
        var initial=MunicipalLunch.wallet(owner,worker);
        require(initial.equals(new MunicipalLunch.Wallet(0,0,4,0,0)) && initial.balance()==4
                && SettlementService.balance(c)==64 && !MunicipalLunch.pending(level,worker),"survey "+initial);
        log("survey=4 wages=0 city=64 worker="+worker);
        // T2 freezes at 1200. Cross midnight exactly once and let the normal C2 tick debit the treasury.
        long day=Math.floorDiv(level.getDayTime(),24000L);
        StandCalendar.set(level,1100);
        require(Math.floorDiv(level.getDayTime(),24000L)==day+1,"next payroll day");
    }

    private static void kitchen() throws Exception {
        var c=context();
        var wages=MunicipalLunch.wallet(owner,worker);
        require(wages.equals(new MunicipalLunch.Wallet(64,0,4,0,0)) && wages.balance()==68
                && SettlementService.balance(c)==0 && chest(CITY).countItem(item(SPUR).getItem())==0,
                "physical salary "+wages);
        // Only after the first wage, fund the two vacancies. No more days pass during the sale.
        for (int i=0;i<2;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        require(SettlementService.balance(c)==128,"cook reserve");
        for (var p:new BlockPos[]{HOUSE,HOUSE.east(),POT,POT.above(4),STORE})
            require(level.isEmptyBlock(p),"occupied "+p);
        bed(HOUSE);
        level.setBlock(POT.above(4),Blocks.STONE.defaultBlockState(),3);
        var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow();
        level.setBlock(POT,block.defaultBlockState(),3);
        var pot=level.getBlockEntity(POT);
        var tank=(IFluidHandler)pot.getClass().getMethod("getInventory").invoke(pot);
        require(tank.fill(new FluidStack(Fluids.WATER,1000),IFluidHandler.FluidAction.EXECUTE)==1000,"fill pot");
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        PrivateEmployment.placeChest(c,STORE);
        var job=SettlementService.vacancy(c,"cook",HOUSE,POT);
        cook=SettlementService.invite(c,job.id());
        SettlementService.hire(c,cook);
        var pantry=chest(STORE);
        pantry.setItem(0,item(FOOD));
        pantry.setItem(1,item("tfc:food/carrot").copyWithCount(2));
        pantry.setItem(2,item("tfc:wood/log/oak"));
        pantry.setItem(3,item(BOWL).copyWithCount(2));
        var calendar=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        calendar.getClass().getMethod("setCalendarTickRate",float.class).invoke(calendar,1f);
        calendar.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(calendar,true);
        require(KitchenJob.local(owner,CORE,MEAL,cook,STORE).phase().equals("PICKUP"),"cook order");
        log("wages=64 survey=4 balance=68 treasury=64->0 fixtureReserve=128 cook="+cook);
    }

    private static void order() {
        StandCalendar.set(level,5500);
        var before=Restaurant.open(owner,MEAL);
        require(before.available()==2 && before.price()==6,"menu");
        refuse(()->MunicipalLunch.request(owner,MEAL,cook,TICKET));
        var stranger=FakePlayerFactory.get(level,new GameProfile(new UUID(12,1),"OtherBoss"));
        refuse(()->MunicipalLunch.request(stranger,MEAL,worker,TICKET));
        from=level.getEntity(worker).position();
        var v=ticket();
        require(v.phase().equals("WALKING") && v.equals(ticket()) && v.wallet().balance()==68
                && before.equals(Restaurant.menu(owner,MEAL)) && MunicipalLunch.pending(level,worker),"early debit "+v);
        refuse(()->SettlementService.dismiss(context(),worker));
        log("walking from="+from+" ticket="+v);
    }

    private static void check(boolean done) {
        var v=ticket();
        var wallet=MunicipalLunch.wallet(owner,worker);
        var menu=Restaurant.menu(owner,MEAL);
        var pantry=chest(STORE);
        var book=SettlementPayroll.get(level);
        require(v.equals(ticket()) && v.phase().equals(done?"DONE":"PAID") && v.wallet().equals(wallet)
                && wallet.equals(new MunicipalLunch.Wallet(64,0,4,2,4)) && wallet.balance()==62
                && MunicipalLunch.pending(level,worker)!=done,"receipt "+v);
        require(menu.sold()==1 && menu.returned()==(done?1:0) && menu.available()==1
                && pantry.countItem(item(SPUR).getItem())==6 && pantry.countItem(item(SOUP).getItem())==1
                && pantry.countItem(item(BOWL).getItem())==(done?1:0),"physical transfer "+menu);
        require(book.account(worker).paidTotal()==64 && book.account(cook).paidTotal()==0
                && book.paidTotal(CORE.asLong())==64 && SettlementService.balance(context())==128
                && owner.getInventory().countItem(item(SPUR).getItem())==0,"wages or treasury changed");
        refuse(()->MunicipalLunch.request(owner,UUID.randomUUID(),worker,TICKET));
        refuse(()->MunicipalLunch.request(owner,MEAL,worker,new UUID(12,7)));
        require(v.equals(ticket()) && menu.equals(Restaurant.menu(owner,MEAL)),"repeat debit");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) { load(); return; }
        if (cook==null) {
            if (SettlementPayroll.get(level).account(worker).paidTotal()==0) return;
            kitchen();
            return;
        }
        if (mode.equals("start") && from==null) {
            var job=KitchenJob.status(owner,MEAL);
            require(!job.phase().equals("HELD"),"held "+job);
            if (clock%300==0) log("cooking "+job.phase()+" day="+level.getDayTime());
            if (job.phase().equals("DONE")) order();
            return;
        }
        var mob=(Mob)level.getEntity(worker);
        var v=ticket();
        if (clock%100==0) log("ticket="+v+" npc="+mob.position()+" hand="+mob.getMainHandItem());
        if (mode.equals("start")) {
            distance+=from.distanceTo(mob.position());
            from=mob.position();
            if (v.phase().equals("WALKING")) return;
            check(false);
            require(distance>.2,"missing walk");
            result="PAID";
        } else {
            if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
            if (!v.phase().equals("DONE")) return;
            require(eating>0 && mob.getMainHandItem().isEmpty(),"missing consumption");
            check(true);
            result="RESUMED";
        }
        log("worker="+worker+" receipt="+TICKET+" wages=64 survey=4 surveySpent=4 wageSpent=2 balance=62"
                +" treasury=128 till=6 sold=1 soup=1 bowls="+Restaurant.menu(owner,MEAL).returned()
                +" replay=stable walk="+distance+" eatingTicks="+eating);
    }

    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=101;z++) level.setChunkForced(x,z,active);
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) force(true);
            require(clock<(mode.equals("start")?3550:450),"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            log(failure.toString());
            failure.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        force(false);
    }
}
