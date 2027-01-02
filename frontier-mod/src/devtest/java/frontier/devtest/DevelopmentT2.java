package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.LandDevelopment;
import frontier.LandSurvey;
import frontier.SettlementService;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** The only crossing is closed in process one. No teleport or simulated survey receipts. */
@EventBusSubscriber(modid="frontier_devtest")
public final class DevelopmentT2 {
    private static final UUID CANCEL=new UUID(9,1), MAIN=new UUID(9,2);
    private static final BlockPos WORK=BASE.offset(12,0,6), LOW=BASE.offset(12,-1,20),
            HIGH=BASE.offset(16,2,24), FOUND=BASE.offset(14,0,22);
    private static String scenario,outcome="T2 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-t2-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume","cancel","cancel-return","cancel-ready")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            scenario=action;
            outcome="T2 START "+action;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" phase="+phase+" ticks="+ticks+" "+last),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void denied(String probe,Runnable action) {
        try {
            action.run();
            throw new AssertionError("unexpected approval "+probe);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            trace("T2 refused "+probe+" "+expected.getMessage());
        }
    }

    private static void gate(boolean closed) {
        for (var p:BlockPos.betweenClosed(BASE.offset(11,0,17),BASE.offset(13,2,17)))
            level.setBlock(p,(closed?Blocks.STONE:Blocks.AIR).defaultBlockState(),2);
    }

    private static void seed() throws Exception {
        SupplyTest.start();
        for (var p:BlockPos.betweenClosed(BASE.offset(9,-1,19),BASE.offset(20,-1,27)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (var p:BlockPos.betweenClosed(BASE.offset(11,-1,16),BASE.offset(13,-1,18)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        gate(true);
        near(WORK);
        owner.getInventory().setItem(7,item(SPUR).copyWithCount(9));
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(FOUND,Blocks.CHEST.defaultBlockState(),3);
        chest(FOUND).setItem(0,new ItemStack(Items.STICK,7));
        chest(WORK).setItem(0,new ItemStack(Items.STICK));
        chest(WORK).setItem(1,new ItemStack(Items.PAPER,2));
        chest(CITY).setItem(1,item(SPUR).copyWithCount(64));
        var c=context();
        var land=Territory.get(level);
        var vacancy=SettlementService.vacancy(c,"artisan",BED,WORK);
        worker=SettlementService.invite(c,vacancy.id());
        SettlementService.hire(c,worker);
        require(LandDevelopment.preview(c,worker,LOW,HIGH).status().contains("сверх обеспечения зарплат"),
                "expected wage reserve, got "+LandDevelopment.preview(c,worker,LOW,HIGH));
        denied("wages",()->LandDevelopment.start(c,CANCEL,worker,LOW,HIGH));
        chest(CITY).setItem(0,item(SPUR).copyWithCount(4));
        var stick=chest(WORK).getItem(0);
        var named=stick.copy();
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,Component.literal("Личная рейка"));
        chest(WORK).setItem(0,named);
        denied("named stick",()->LandDevelopment.start(c,CANCEL,worker,LOW,HIGH));
        require(SettlementService.balance(c)==68 && LandDevelopment.reserved(c)==0,"paid for named stick");
        chest(WORK).setItem(0,stick);
        denied("too large",()->LandDevelopment.start(c,CANCEL,worker,LOW,HIGH.offset(100,0,100)));
        var quote=LandDevelopment.preview(c,worker,HIGH,LOW);
        require(quote.area()==25 && quote.budget()==4 && SettlementService.balance(c)==68
                && LandDevelopment.reserved(c)==0,"preview changed funds or plot "+quote);
        LandDevelopment.start(c,CANCEL,worker,LOW,HIGH);
        LandDevelopment.start(c,CANCEL,worker,LOW,HIGH);
        require(SettlementService.balance(c)==64 && LandDevelopment.reserved(c)==25,"double charge");
        denied("competing post",()->land.found(UUID.randomUUID(),LOW,HIGH));
        denied("outside border",()->land.reserve(c.town().id(),OWNER,Territory.Kind.STORAGE,List.of(LOW.above())));
        denied("early approval",()->LandDevelopment.approve(c,CANCEL));
        denied("dismissal",()->SettlementService.dismiss(c,worker));
        LandDevelopment.pause(c,CANCEL);
        LandDevelopment.resume(c,CANCEL);
        LandDevelopment.cancel(c,CANCEL);
        LandDevelopment.cancel(c,CANCEL);
        require(SettlementService.balance(c)==68 && LandDevelopment.reserved(c)==0,"incorrect refund");
        LandDevelopment.start(c,MAIN,worker,LOW,HIGH);
    }
    private static LandDevelopment.View view() {
        return LandDevelopment.list(context()).stream().filter(j->MAIN.equals(j.id())).findFirst().orElseThrow();
    }
    private static void blocked(LandDevelopment.View j) {
        var c=context();
        require(j.phase().equals("BLOCKED") && j.held()==4 && j.paid()==0 && j.visited()==0
                && SettlementService.balance(c)==64 && LandDevelopment.reserved(c)==25
                && Territory.get(level).area(c.town().id())==512 && chest(WORK).getItem(0).isEmpty()
                && chest(WORK).countItem(Items.PAPER)==1 && LandDevelopment.earnings(c,worker)==0,"broken escrow "+j);
    }
    private static void resume() {
        StandCalendar.set(level,1200);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(WORK);
        owner.getInventory().setItem(7,item(SPUR).copyWithCount(9));
        level.players().add(owner);
        var j=view();
        worker=j.worker();
        blocked(j);
        var c=context();
        denied("after restart",()->Territory.get(level).reserve(c.town().id(),OWNER,
                Territory.Kind.STORAGE,List.of(LOW.above())));
        gate(false);
        LandDevelopment.resume(context(),MAIN);
        previous=null;
    }
    private static boolean inspect() {
        var j=view();
        var c=context();
        String progress=j.phase()+" "+j.visited()+" "+j.status();
        if (!progress.equals(last)) trace("T2 "+(last=progress));
        require(ticks<2160,"survey timeout "+j);
        var purse=owner.getInventory().getItem(7);
        require(purse.is(item(SPUR).getItem()) && purse.getCount()==9,"personal purse changed");
        if (scenario.equals("seed")) {
            var target=LandDevelopment.points(j).getFirst();
            if (!j.phase().equals("BLOCKED") || !j.status().equals("Нет пути к точке "+target.toShortString())) {
                wait=0;
                return false;
            }
            if (++wait<20) return false;
            blocked(j);
            outcome="FRONTIER T2 SEED PASS worker="+worker+" held=4 paid=0 area=512 closed=true refund=4";
            return true;
        }
        var npc=level.getEntity(worker);
        if (npc==null) return false;
        if (previous!=null && previous.distanceToSqr(npc.position())>0.0001) walked++;
        previous=npc.position();
        var land=Territory.get(level);
        var town=c.town().id();
        require(land.earnings(town,worker)==j.paid() && LandDevelopment.earnings(c,worker)==j.paid(),"earnings "+j);
        if (j.phase().equals("CANCELLED")) {
            int paid=scenario.equals("cancel-ready")?4:0;
            int visited=scenario.equals("cancel")?1:4;
            require(walked>10 && j.held()==0 && j.paid()==paid && j.visited()==visited
                    && LandDevelopment.reserved(c)==0 && land.area(town)==512 && !land.inside(town,FOUND)
                    && LandSurvey.get(level).at(FOUND)==null && chest(FOUND).countItem(Items.STICK)==7
                    && SettlementService.balance(c)==68-paid,"cancelled expedition "+j);
            if (chest(WORK).countItem(Items.STICK)==0) return false;
            require(chest(WORK).countItem(Items.STICK)==1 && chest(WORK).countItem(Items.PAPER)==1,"tool return");
            denied("cancelled approval",()->LandDevelopment.approve(c,MAIN));
            outcome="FRONTIER T2 CANCEL PASS worker="+worker+" steps="+walked+" visited="+visited
                    +" paid="+paid+" refund="+(4-paid)+" treasury="+(68-paid)+" area=512 scenario="+scenario;
            return true;
        }
        boolean ready=j.phase().equals("READY");
        require(j.paid()==(ready?4:0) && j.held()+j.paid()==4 && SettlementService.balance(c)==64,
                "allowance before physical return "+j);
        if (phase==0 && j.visited()==1) {
            LandDevelopment.pause(c,MAIN);
            phase=1;
        }
        if (phase==1) {
            require(j.visited()==1 && j.held()==4 && j.paid()==0,"progress during pause");
            if (++wait<30) return false;
            if (scenario.equals("cancel")) {
                LandDevelopment.cancel(c,MAIN);
                LandDevelopment.cancel(c,MAIN);
                phase=3;
                return false;
            }
            LandDevelopment.resume(c,MAIN);
            phase=2;
        }
        if (scenario.equals("cancel-return") && j.visited()==4) {
            require(!ready && chest(WORK).countItem(Items.STICK)==0,"missed return journey");
            LandDevelopment.cancel(c,MAIN);
            LandDevelopment.cancel(c,MAIN);
            return false;
        }
        if (!ready) return false;
        require(phase==2 && walked>10 && land.area(town)==512 && !land.inside(town,FOUND)
                && LandSurvey.get(level).at(FOUND)==null && chest(WORK).countItem(Items.STICK)==1
                && chest(WORK).countItem(Items.PAPER)==1 && LandDevelopment.reserved(c)==25,"premature title "+j);
        if (scenario.equals("cancel-ready")) {
            LandDevelopment.cancel(c,MAIN);
            LandDevelopment.cancel(c,MAIN);
            return false;
        }
        LandDevelopment.approve(c,MAIN);
        LandDevelopment.approve(c,MAIN);
        denied("cancel approved",()->LandDevelopment.cancel(c,MAIN));
        require(land.area(town)==537 && land.inside(town,FOUND) && !land.inside(town,BASE.offset(12,0,17))
                && LandSurvey.get(level).at(FOUND)!=null && chest(FOUND).countItem(Items.STICK)==7
                && LandDevelopment.reserved(c)==0 && SettlementService.balance(c)==64
                && LandDevelopment.earnings(c,worker)==4 && view().phase().equals("APPROVED"),"approval "+view());
        outcome="FRONTIER T2 RESUME PASS worker="+worker+" steps="+walked+" paid=4 held=0 treasury=64 area=537 legacy=7";
        return true;
    }
    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=101;z++) level.setChunkForced(x,z,active);
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            if (ticks==90) {
                if (scenario.equals("seed")) seed();
                else resume();
            }
            if (!inspect()) return;
        } catch(Throwable failure) {
            outcome="ASSERTFAIL T2 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        level.players().remove(owner);
        force(false);
    }
}
