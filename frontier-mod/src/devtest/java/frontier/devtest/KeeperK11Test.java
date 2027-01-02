package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Resume the accepted K8 WAITING world. Two employees share a cook, never a purse or a receipt. */
@EventBusSubscriber(modid="frontier_devtest")
public final class KeeperK11Test {
    private static final UUID FIRST=new UUID(13,80);
    private static final String BOWL="tfc:ceramic/bowl",SOUP="tfc:food/vegetables_soup";
    private static final BlockPos HOME11=BASE.offset(17,0,13);
    private static String mode,result="IDLE",info="";
    private static UUID artisan,cook,second;
    private static int clock,eating,done;
    private static boolean ready,opened;
    private static Vec3 lastPos;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-k11-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            if (SettlementRoster.get(level).towns().isEmpty()) return 0;
            mode=action;
            result="RUNNING";
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER K11 "+result+" "+info),true);
            return 1;
        })));
    }

    private static void denied(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException|IllegalStateException expected) {return;}
        throw new AssertionError("foreign or duplicate purchase");
    }

    private static int stock(String id) { return chest(TARGET).countItem(item(id).getItem()); }

    private static void prepare() {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(CORE);
        level.players().add(owner);
        var town=context().town();
        for (var r:town.residents()) if (town.vacancy(r.vacancy()).role().equals("artisan")) artisan=r.npc();
        cook=KitchenJob.status(owner,FIRST).cook();
        require(!KeeperLunch.privateOrder(owner,FIRST) && artisan!=null && FIRST.equals(ResidentDining.latest(owner,artisan)),
                "no original K8 receipt");
        if (mode.equals("resume")) {
            for (var p:town.residences()) if (p.form()==SettlementResidency.Form.PRIVATE) worker=p.npc();
            second=KeeperLunch.latest(owner,worker);
            verify(false);
            return;
        }
        require(MunicipalLunch.status(owner,artisan,FIRST).phase().equals("WAITING")
                && Supper.remainder(owner,FIRST).equals("FRESH") && stock(SPUR)==0 && stock(SOUP)==1
                && DiningRoom.revision(level)==0,"need K8 start world");
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        bed(HOME11);
        for (var p:new BlockPos[]{SOURCE,CASH}) {
            near(p);
            owner.getInventory().selected=7;
            owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
            PrivateEmployment.placeChest(context(),p);
        }
        near(SOURCE);
        worker=PrivateEmployment.sign(context(),HOME11,SOURCE,CASH);
        require(PrivateEmployment.canWork(level,worker,OWNER),"keeper cannot start work");
        chest(CASH).setItem(0,item(SPUR).copyWithCount(6));
        near(CORE);
    }

    private static void money(long municipal,long wallet,int till) {
        var wages=PrivateEmployment.view(context(),worker);
        require(wages.balance()==wallet && wages.paid()==6 && wages.owed()==0 && chest(CASH).isEmpty()
                && SettlementPayroll.get(level).account(worker)==null && !MunicipalLunch.pending(level,worker)
                && MunicipalLunch.wallet(owner,artisan).balance()==municipal && SettlementService.balance(context())==122
                && SettlementPayroll.get(level).paidTotal(CORE.asLong())==6 && stock(SPUR)==till
                && owner.getInventory().countItem(item(SPUR).getItem())==0,"payers or till "+wages+" till="+stock(SPUR));
    }

    private static void open() throws Exception {
        money(0,6,6);
        near(TARGET);
        var first=Restaurant.menu(owner,FIRST);
        require(first.sold()==1 && first.returned()==1 && stock(BOWL)==1 && stock(SOUP)==0
                && Supper.remainder(owner,FIRST).equals("FRESH"),"K8 not finished "+first);
        var menu=SupperK6Test.menuActions();
        String command="/frontier-supper open "+context().town().id()+" "+cook+" "
                +TARGET.getX()+" "+TARGET.getY()+" "+TARGET.getZ()+" "+DiningRoom.revision(level);
        require(menu.contains(command),"missing opening button after K8 "+menu);
        require(level.getServer().getCommands().getDispatcher().execute(command.substring(1),
                owner.createCommandSourceStack())==1,"failed to open");
        require(KeeperLunch.latest(owner,worker)==null && !KeeperLunch.pending(level,worker),"owner made a purchase");
        near(CORE);
        lastPos=level.getEntity(worker).position();
        opened=true;
        System.out.println("FRONTIER K11 OPEN artisan="+artisan+" first="+FIRST+" keeper="+worker+" wallet=6 treasury=122 till=6");
    }

    private static void verify(boolean complete) {
        money(0,0,12);
        require(KeeperLunch.privateOrder(owner,second) && second.equals(KeeperLunch.latest(owner,worker))
                && FIRST.equals(ResidentDining.latest(owner,artisan)) && FIRST.equals(Supper.source(owner,second))
                && Supper.remainder(owner,FIRST).equals("USED") && KeeperLunch.pending(level,worker)!=complete
                && !MunicipalLunch.pending(level,artisan) && !KeeperLunch.pending(level,artisan),"identity or source");
        var bill=KeeperLunch.reservedStatus(owner,worker,second);
        require(bill.phase().equals(complete?"DONE":"PAID") && bill.fed()==complete
                && bill.equals(KeeperLunch.status(owner,bill.receipt()))
                && !bill.receipt().equals(MunicipalLunch.status(owner,artisan,FIRST).receipt()),"receipt "+bill);
        denied(()->MunicipalLunch.status(owner,artisan,second));
        denied(()->KeeperLunch.reservedStatus(owner,worker,FIRST));
        denied(()->KeeperLunch.cancel(owner,worker,second));
        denied(()->Supper.collect(owner,second,1,6));
        near(TARGET);
        var menu=Restaurant.menu(owner,second);
        require(menu.sold()==1 && menu.returned()==(complete?1:0) && stock(SOUP)==0
                && stock(BOWL)==(complete?1:0),"second tray "+menu);
        near(CORE);
        info="keeper="+worker+" order="+second+" ticket="+bill.receipt()+" artisan="+artisan+" first="+FIRST
                +" private=0 municipal=0 paid=6 treasury=122 till=12 bowls="+stock(BOWL)
                +" pot=USED walk="+distance+" eating="+eating+" ticks="+clock;
    }

    private static void start() throws Exception {
        if (!ready) {
            var a=PrivateEmployment.view(context(),worker);
            info="wages="+a+" tick="+clock;
            require(a.paid()==a.balance() && a.paid()+chest(CASH).countItem(item(SPUR).getItem())==6
                    && stock(SPUR)==0 && MunicipalLunch.wallet(owner,artisan).balance()==6
                    && KeeperLunch.latest(owner,worker)==null,"early debit "+info);
            if (a.paid()<6) return;
            money(6,6,0);
            StandCalendar.set(level,5500);
            ready=true;
            return;
        }
        if (!opened) {
            var first=MunicipalLunch.status(owner,artisan,FIRST);
            info="first="+first.phase()+" tick="+clock;
            require(!KeeperLunch.pending(level,worker) && PrivateEmployment.view(context(),worker).balance()==6,
                    "private debit during K8");
            if (first.phase().equals("DONE")) open();
            return;
        }
        require(owner.distanceToSqr(Vec3.atCenterOf(TARGET))>36 && !CourierJob.pending(level,worker),
                "owner at counter or worker on trip");
        var mob=(Mob)level.getEntity(worker);
        var id=KeeperLunch.latest(owner,worker);
        if (id==null) {
            info="no order tick="+clock+" keeper="+mob.position();
            money(0,6,6);
            return;
        }
        if (second==null) second=id;
        var bill=KeeperLunch.reservedStatus(owner,worker,id);
        require(second.equals(id) && FIRST.equals(Supper.source(owner,id)) && KeeperLunch.privateOrder(owner,id)
                && KeeperLunch.pending(level,worker),"lost ticket");
        info="second="+bill.phase()+" tick="+clock+" keeper="+mob.position();
        if (bill.phase().equals("WALKING") || bill.phase().equals("PAID")) distance+=lastPos.distanceTo(mob.position());
        lastPos=mob.position();
        if (!bill.phase().equals("PAID")) {
            money(0,6,6);
            require(!bill.phase().equals("HELD") && !bill.phase().equals("COOK"),"unexpected phase "+info);
            return;
        }
        require(distance>.2,"no observed walk to counter");
        verify(false);
        result="PAID";
    }

    private static void resume() {
        var bill=KeeperLunch.reservedStatus(owner,worker,second);
        var mob=(Mob)level.getEntity(worker);
        if (mob.isUsingItem() && mob.getUseItem().is(item(SOUP).getItem())) eating++;
        info="phase="+bill.phase()+" tick="+clock+" hand="+mob.getMainHandItem();
        if (!bill.phase().equals("DONE")) return;
        if (done==0) done=clock;
        if (clock-done<160) return;
        require(eating>0 && mob.getMainHandItem().isEmpty(),"missing consumption");
        verify(true);
        result="PASS";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<(mode.equals("start")?3700:610),"timeout "+info);
            if (clock<90) return;
            if (clock==90) prepare();
            else if (mode.equals("start")) start();
            else resume();
            if (clock%300==0) System.out.println("FRONTIER K11 "+info);
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL";
            info="tick="+clock+" "+failure;
            failure.printStackTrace();
        }
        System.out.println("FRONTIER K11 "+result+" "+info);
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
