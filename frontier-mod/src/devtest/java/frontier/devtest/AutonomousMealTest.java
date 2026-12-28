package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** The test proprietor can offer a service and sign an advance, but never calls a buyer API. */
@EventBusSubscriber(modid="frontier_devtest")
public final class AutonomousMealTest {
    private static final String BOWL="tfc:ceramic/bowl", SOUP="tfc:food/vegetables_soup";
    private static String mode,result="IDLE",info="";
    private static int clock,eating,done;
    private static UUID cook,order,town;
    private static double distance;
    private static Vec3 previous;
    private static boolean boiled,paid;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-automeal-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","pickup","fed"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()!=action.equals("start")) return 0;
            mode=action;
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER AUTO "+result+" "+info),true);
            return 1;
        })));
    }

    private static void denied(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException|IllegalStateException expected) {return;}
        throw new AssertionError("accepted stale or foreign request");
    }

    private static int stock(String id) {return chest(TARGET).countItem(item(id).getItem());}
    private static void service(boolean open) throws Exception {
        var args=town+" "+cook+" "+TARGET.getX()+" "+TARGET.getY()+" "+TARGET.getZ()+" "+DiningRoom.revision(level);
        var command="/frontier-supper "+(open?"open ":"close ")+args;
        var menu=SupperK6Test.menuActions();
        require(menu.contains(command) && menu.stream().noneMatch(s->s.startsWith("/frontier-supper worker ")),
                "wrong controls "+menu+" wanted="+command);
        long version=DiningRoom.revision(level);
        var dispatcher=level.getServer().getCommands().getDispatcher();
        require(dispatcher.execute(command.substring(1),owner.createCommandSourceStack())==1,"service command failed");
        require(DiningRoom.revision(level)==version+1,"revision");
        denied(()->DiningRoom.configure(owner,town,cook,TARGET,version,open));
    }

    private static void checkNoOrder(int funds) {
        require(ResidentDining.latest(owner,worker)==null && !MunicipalLunch.pending(level,worker)
                && MunicipalLunch.wallet(owner,worker).balance()==funds && SettlementService.balance(context())==128-funds
                && stock(SPUR)==0 && stock(BOWL)==1 && stock("tfc:wood/log/oak")==1
                && stock("tfc:food/carrot")==2 && stock(FOOD)==1 && stock(SOUP)==0,"unexpected order or charge");
    }

    private static void finish(String stage) {
        result=stage;
        info="worker="+worker+" order="+order+" cook="+cook+" wallet="+MunicipalLunch.wallet(owner,worker).balance()
                +" treasury="+SettlementService.balance(context())+" till="+stock(SPUR)+" bowls="+stock(BOWL)
                +" pot="+Supper.remainder(owner,order)+" walk="+distance+" eating="+eating+" ticks="+clock;
    }

    private static void start() throws Exception {
        if (clock<160) return;
        if (clock==160) {
            var commands=level.getServer().getCommands().getDispatcher().getRoot();
            require(commands.getChild("frontier-supper").getChild("worker")==null
                    && commands.getChild("frontier-restaurant").getChild("artisan")==null
                    && commands.getChild("frontier-restaurant").getChild("keeper")==null,"forced payment command");
            var visitor=FakePlayerFactory.get(level,new GameProfile(new UUID(14,101),"OtherBoss"));
            visitor.setPos(owner.position());
            denied(()->DiningRoom.configure(visitor,town,cook,TARGET,DiningRoom.revision(level),true));
            service(true);
        }
        if (clock<=300) checkNoOrder(0);
        if (clock==300) {
            service(false);
            MunicipalAdvance.issue(context(),worker,12);
        }
        if (clock>=300 && clock<=440) checkNoOrder(12);
        if (clock<440) return;
        if (clock==440) {
            service(true);
            near(CORE);
            var cal=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            cal.getClass().getMethod("setCalendarTickRate",float.class).invoke(cal,1f);
            cal.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(cal,true);
            System.out.println("FRONTIER AUTO refusal=unfunded,closed,foreign,stale advance=12 manual=absent");
            return;
        }
        require(owner.distanceToSqr(Vec3.atCenterOf(TARGET))>36 && stock(SPUR)==0
                && MunicipalLunch.wallet(owner,worker).balance()==12,"remote bill or proprietor at till");
        var id=ResidentDining.latest(owner,worker);
        if (id==null) {
            if (clock%200==0) {
                near(TARGET);
                try {info="menu="+SupperK6Test.menuActions();} finally {near(CORE);}
                System.out.println("FRONTIER AUTO idle "+info);
            }
            return;
        }
        if (order==null) order=id;
        require(id.equals(order),"second booking");
        var v=MunicipalLunch.status(owner,worker,order);
        info=v.toString();
        if (v.phase().equals("COOK")) boiled=true;
        if (!v.phase().equals("WAITING")) return;
        require(boiled && stock(SOUP)==1 && stock(BOWL)==0 && stock("tfc:wood/log/oak")==0
                && Supper.remainder(owner,order).equals("FRESH"),"first serving");
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        finish("WAITING");
    }

    private static void resume() throws Exception {
        var mob=(Mob)level.getEntity(worker);
        var v=MunicipalLunch.status(owner,worker,order);
        info=v.toString();
        if (mode.equals("pickup") && !paid) {
            distance+=previous.distanceTo(mob.position());
            previous=mob.position();
            if (v.phase().equals("WALKING")) {
                require(v.wallet().balance()==12 && stock(SPUR)==0,"charged before arrival");
                return;
            }
            require(v.phase().equals("PAID") && distance>.2,"payment without walk "+v);
            paid=true;
        }
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
        if (!v.phase().equals("DONE")) return;
        if (done==0) done=clock;
        require(v.wallet().balance()==6 && stock(SPUR)==6 && stock(BOWL)==1 && stock(SOUP)==0
                && order.equals(ResidentDining.latest(owner,worker)) && !MunicipalLunch.pending(level,worker)
                && SettlementService.balance(context())==116 && Supper.remainder(owner,order).equals("FRESH"),
                "duplicate payment or lost bowl");
        if (clock-done<160) return;
        if (mode.equals("pickup")) require(eating>0 && paid,"no real meal");
        near(TARGET);
        require(SupperK6Test.menuActions().stream().anyMatch(x->x.startsWith("/frontier-supper single ")),
                "second serving must be available to a hungry buyer");
        finish(mode.equals("pickup")?"EATEN":"FED");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            if (mode.equals("start")) {
                StandCalendar.set(level,1200);
                cook=MunicipalK8Test.setup();
                town=context().town().id();
            } else {
                near(CORE);
                var t=context().town();
                town=t.id();
                for (var r:t.residents()) if (t.vacancy(r.vacancy()).role().equals("artisan")) worker=r.npc();
                order=ResidentDining.latest(owner,worker);
                cook=KitchenJob.status(owner,order).cook();
                require(order!=null && DiningRoom.revision(level)==3,"lost order or service");
                previous=level.getEntity(worker).position();
                if (mode.equals("pickup")) {
                    require(MunicipalLunch.status(owner,worker,order).phase().equals("WAITING"),"wrong resume phase");
                    StandCalendar.set(level,5500);
                } else StandCalendar.set(level,6700);
            }
            return;
        }
        if (mode.equals("start")) start(); else resume();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("start")?3750:690),"timeout "+info);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            info="tick="+clock+" "+failure;
            failure.printStackTrace();
        }
        System.out.println("FRONTIER AUTO "+result+" "+info);
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
