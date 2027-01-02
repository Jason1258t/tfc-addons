package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Disposable stand. Save at PAID, before the real Easy NPC starts using the TFC soup. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KeeperLunchTest {
    private static final UUID RECEIPT=new UUID(8,3);
    private static final String BOWL="tfc:ceramic/bowl", SOUP="tfc:food/vegetables_soup";
    private static String mode, result="NOT_STARTED", stage;
    private static long city, date;
    private static Vec3 from;
    private static double distance;
    private static int eating;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var command=Commands.literal("frontier-k3-test").requires(src->src.hasPermission(2));
        for (String action:new String[]{"start","harvest","resume"}) {
            command.then(Commands.literal(action).executes(c->{
                require(mode==null && result.equals("NOT_STARTED"),"single K3 instance");
                mode=action;
                result="RUNNING";
                stage="loading";
                ticks=phase=walked=0;
                previous=null;
                c.getSource().sendSuccess(()->Component.literal("K3 "+action),true);
                return 1;
            }));
        }
        command.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(result+" stage="+stage+" ticks="+ticks),true);
            return 1;
        }));
        event.getDispatcher().register(command);
    }

    private static void reopen(boolean afterPayment) {
        if (owner==null || owner.serverLevel()!=level)
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(afterPayment ? TARGET : FARM);
        if (!level.players().contains(owner)) level.players().add(owner);
        if (!afterPayment) StandCalendar.set(level,1200);
        farmer=worker=null;
        for (var p:context().town().residences()) {
            if (p.form()==SettlementResidency.Form.INDEPENDENT) farmer=p.npc();
            if (p.form()==SettlementResidency.Form.PRIVATE) worker=p.npc();
        }
        require(farmer!=null && afterPayment==(worker!=null),"unexpected resident list");
        require(level.getEntity(farmer)!=null,"missing saved farmer");
    }

    private static long creation(CompoundTag ingredient) {
        var food=ingredient.getCompound("components").getCompound("tfc:food");
        require(food.contains("creation_date",Tag.TAG_LONG),"missing food date "+ingredient);
        return food.getLong("creation_date");
    }

    private static long cabbageDate() {
        var counter=chest(TARGET);
        int found=0;
        long day=-1;
        for (int i=0;i<counter.getContainerSize();i++) {
            var dish=counter.getItem(i);
            if (!dish.is(item(SOUP).getItem())) continue;
            var n=(CompoundTag)dish.save(level.registryAccess());
            var ingredients=n.getCompound("components").getList("tfc:ingredients",Tag.TAG_COMPOUND);
            int count=0;
            for (var ingredient:ingredients) {
                var in=(CompoundTag)ingredient;
                if (!FOOD.equals(in.getString("id"))) continue;
                long observed=creation(in);
                require(day==-1 || day==observed,"dish lineage mismatch");
                day=observed;
                count++;
            }
            require(count==1,"one cabbage per recipe");
            found++;
        }
        require(found>0 && day>=0,"missing soup lineage");
        return day;
    }

    private static void receipt(boolean done) {
        var before=KeeperLunch.status(owner,RECEIPT);
        var replay=KeeperLunch.request(owner,MealTest.MEAL,worker,RECEIPT);
        var balance=PrivateEmployment.view(context(),worker);
        var counter=chest(TARGET);
        var menu=Restaurant.menu(owner,MealTest.MEAL);
        require(before.equals(replay) && replay.phase().equals(done?"DONE":"PAID") && replay.fed()==done,
                "meal replay "+before+" "+replay);
        require(balance.paid()==6 && balance.owed()==0 && balance.balance()==0 && "ACTIVE".equals(balance.state())
                && replay.balance()==0 && replay.paid()==6 && chest(CASH).isEmpty(),"wrong wages "+balance);
        require(menu.sold()==1 && menu.returned()==(done?1:0) && menu.available()==1
                && counter.countItem(item(SPUR).getItem())==6 && counter.countItem(item(SOUP).getItem())==1
                && counter.countItem(item(BOWL).getItem())==(done?1:0),"till or serving mismatch "+menu);
        require(FarmMarket.view(level,farmer).balance()==3 && SettlementService.balance(context())==city
                && owner.getInventory().countItem(item(SPUR).getItem())==0 && cabbageDate()==date,"other account debited");
        try {
            KeeperLunch.request(owner,MealTest.MEAL,farmer,RECEIPT);
            throw new AssertionError("foreign receipt");
        } catch (IllegalArgumentException expected) { /* bound to the employee */ }
    }

    private static void lunch() {
        StandCalendar.set(level,5500);
        near(TARGET);
        var before=Restaurant.open(owner,MealTest.MEAL);
        require(before.available()==2 && before.price()==6 && !CourierJob.pending(level,worker),"menu or trip");
        city=SettlementService.balance(context());
        date=creation((CompoundTag)cargo.save(level.registryAccess()));
        require(cabbageDate()==date,"source vs soup date");
        var wages=PrivateEmployment.view(context(),worker);
        require(wages.paid()==5 && wages.balance()==5 && wages.owed()==1 && chest(CASH).isEmpty(),"prepayment "+wages);
        try {
            KeeperLunch.request(owner,MealTest.MEAL,worker,RECEIPT);
            throw new AssertionError("five spurs bought a six spur dish");
        } catch (IllegalArgumentException refusal) {
            require(refusal.getMessage().contains("Не хватает заработка"),"wrong refusal "+refusal);
        }
        require(before.equals(Restaurant.menu(owner,MealTest.MEAL)) && PrivateEmployment.view(context(),worker).equals(wages)
                && chest(TARGET).countItem(item(SPUR).getItem())==0,"refusal changed inventory");
        chest(CASH).setItem(0,item(SPUR));
        var six=PrivateEmployment.repay(context(),worker);
        require(six.paid()==6 && six.balance()==6 && six.owed()==0,"repayment "+six);
        from=level.getEntity(worker).position();
        var ticket=KeeperLunch.request(owner,MealTest.MEAL,worker,RECEIPT);
        require(ticket.phase().equals("WALKING") && ticket.balance()==6 && !ticket.fed(),"debit before arrival");
        trace("K3 refusedAt=5 repaid=6 city="+city+" date="+date+" from="+from+" worker="+worker);
    }

    private static boolean pay() throws Exception {
        if (stage.equals("provision")) {
            if (mode.equals("harvest")) {
                if (phase==0) {
                    var offered=FarmMarket.view(level,farmer);
                    if (offered==null || offered.free()==0 || offered.period()!=level.getGameTime()/24000L) return false;
                    require(offered.stock().is(item(FOOD).getItem()),"harvest stock "+offered);
                    trace("K3 existing farmer="+farmer+" lot="+offered.lot()+" stock="+offered.stock().save(level.registryAccess()));
                    if (!MealTest.dispatch(5)) return false;
                } else if (!MealTest.pickup()) return false;
            } else if (!MealTest.provision(5)) return false;
            phase=1;
            previous=null;
            stage="cooking";
        }
        if (stage.equals("cooking")) {
            if (!MealTest.serve()) return false;
            stage="wages";
        }
        if (stage.equals("wages")) {
            if (PrivateEmployment.view(context(),worker).owed()!=1) return false;
            lunch();
            stage="walking";
        }
        var state=KeeperLunch.status(owner,RECEIPT);
        var now=level.getEntity(worker).position();
        distance+=from.distanceTo(now);
        from=now;
        if (ticks%100==0) trace("K3 "+state+" pos="+now);
        if (state.phase().equals("WALKING")) return false;
        receipt(false);
        require(distance>.2,"no observed movement to the counter");
        result="FRONTIER K3 PAID source="+mode+" refusedAt=5 paid=6 balance=0 till=6 soup=1 bowls=0 walk="+distance
                +" worker="+worker+" order="+ORDER+" meal="+MealTest.MEAL+" receipt="+RECEIPT+" city="+city+" farmer=3 sourceDate="+date+" ingredientDate="+cabbageDate();
        return true;
    }

    private static boolean resume() {
        var state=KeeperLunch.status(owner,RECEIPT);
        var mob=(Mob)level.getEntity(worker);
        if (stage.equals("loading")) {
            city=SettlementService.balance(context());
            date=cabbageDate();
            receipt(false);
            stage="eating";
        }
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
        if (ticks%50==0) trace("K3 "+state+" mob="+mob.position()+" held="+mob.getMainHandItem()+" eatingTicks="+eating);
        if (!state.phase().equals("DONE")) return false;
        receipt(true);
        require(eating>0 && mob.getMainHandItem().isEmpty(),"missing consumption or retained bowl");
        result="FRONTIER K3 PASS worker="+worker+" receipt="+RECEIPT+" paid=6 balance=0 owed=0 till=6 soup=1 bowls=1 replay=stable"
                +" eatingTicks="+eating+" city="+city+" farmer=3 cabbageDate="+date;
        return true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (mode==null) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1)
                for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (ticks==90) {
                if (mode.equals("start")) start();
                else reopen(mode.equals("resume"));
                if (!mode.equals("resume")) stage="provision";
            }
            require(ticks<6000,"timeout "+stage);
            if (!(mode.equals("resume") ? resume() : pay())) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL K3 "+failure;
            failure.printStackTrace();
        }
        trace(result);
        mode=null;
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
