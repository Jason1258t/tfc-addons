package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.MunicipalAdvance;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import net.minecraft.nbt.CompoundTag;
import frontier.MunicipalLunch;
import frontier.SettlementPayroll;
import frontier.SettlementService;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Isolated overworld. Two real contracts and one treasury. Stop normally between commands. */
@EventBusSubscriber(modid="frontier_devtest")
public final class AdvanceA1 {
    private static final BlockPos WORK=BASE.offset(12,0,6), OTHER=BASE.offset(21,0,6), SECOND=BASE.offset(21,0,2);
    private static final String COG="numismatics:cog";
    private static UUID second;
    private static String scenario,outcome="A1 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-a1-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            scenario=action;
            outcome="A1 START "+action;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" ticks="+ticks),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void denied(String probe,Runnable action) {
        try {
            action.run();
            throw new AssertionError("unexpected advance "+probe);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            trace("A1 refused "+probe+" "+expected.getMessage());
        }
    }

    private static UUID hire(BlockPos bed,BlockPos work) {
        var c=context();
        level.setBlock(work,Blocks.CHEST.defaultBlockState(),3);
        var vacancy=SettlementService.vacancy(c,"artisan",bed,work);
        var npc=SettlementService.invite(c,vacancy.id());
        denied("invited",()->MunicipalAdvance.issue(c,npc,12));
        SettlementService.hire(c,npc);
        require(MunicipalLunch.wallet(owner,npc).balance()==0
                && MunicipalAdvance.view(c,npc).equals(new MunicipalAdvance.View(64,0,64,true)),"automatic advance");
        return npc;
    }

    private static CompoundTag page(LandBook.Action action,UUID id,long nonce,int choice) throws Exception {
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                net.minecraft.server.level.ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        return (CompoundTag)method.invoke(null,owner,CORE,
                new LandBook.Request(owner.containerMenu.containerId,action,CORE,CORE,CORE,id,nonce,choice));
    }

    private static void sign() throws Exception {
        near(CORE);
        var previous=owner.containerMenu;
        owner.containerMenu=new FactoriaCoreMenu(32,owner.getInventory(),CORE);
        try {
            var review=page(LandBook.Action.ADVANCE_REVIEW,LandBook.NONE,0,0);
            require(review.getInt("Employees")==2 && review.contains("Offer"),"no review "+review.getString("Error"));
            int index=review.getUUID("Employee").equals(worker)?0:1;
            var person=review.getUUID("Employee");
            var other=person.equals(worker)?second:worker;
            long first=review.getLong("Offer");
            require(!page(LandBook.Action.ADVANCE,other,first,12).getBoolean("Success"),"swapped employee");
            require(!page(LandBook.Action.ADVANCE,person,first,12).getBoolean("Success"),"reused rejected offer");
            require(SettlementService.balance(context())==128,"review consumed coins");
            review=page(LandBook.Action.ADVANCE_REVIEW,LandBook.NONE,0,index);
            require(review.getUUID("Employee").equals(worker),"changed roster");
            var response=page(LandBook.Action.ADVANCE,worker,review.getLong("Offer"),12);
            require(response.getBoolean("Success") && response.getInt("Advanced")==12
                    && response.getInt("Remaining")==52 && !response.contains("Offer"),"advance "+response.getString("Error"));
            require(!page(LandBook.Action.ADVANCE,worker,review.getLong("Offer"),12).getBoolean("Success"),"replay");
        } finally {owner.containerMenu=previous;near(WORK);}
    }

    private static void seed() throws Exception {
        SupplyTest.start();
        near(WORK);
        bed(SECOND);
        var cash=chest(CITY);
        cash.setItem(0,item(COG));
        cash.setItem(1,item(SPUR).copyWithCount(64));
        worker=hire(BED,WORK);
        second=hire(SECOND,OTHER);
        var c=context();
        var stranger=FakePlayerFactory.get(level,new GameProfile(new UUID(12,35),"OtherBoss"));
        stranger.setPos(owner.position());
        var forged=new SettlementService.Context(level,stranger,c.core(),c.roster(),c.town());
        denied("stranger",()->MunicipalAdvance.issue(forged,worker,12));
        denied("farmer",()->MunicipalAdvance.issue(c,farmer,12));
        denied("zero",()->MunicipalAdvance.issue(c,worker,0));
        denied("over",()->MunicipalAdvance.issue(c,worker,65));
        require(SettlementService.balance(c)==128,"hiring or refusal consumed coins");
        ItemStack spurs=cash.removeItem(1,64);
        denied("no change",()->MunicipalAdvance.issue(c,worker,12));
        ItemStack cog=cash.removeItem(0,1);
        denied("empty",()->MunicipalAdvance.issue(c,worker,12));
        require(cog.getCount()==1 && spurs.getCount()==64 && MunicipalLunch.wallet(owner,worker).balance()==0,
                "refused advance changed funds");
        cash.setItem(0,cog);
        cash.setItem(1,spurs);
        sign();
        require(MunicipalAdvance.view(c,worker).equals(new MunicipalAdvance.View(64,12,52,false))
                && SettlementService.balance(c)==116 && MunicipalLunch.wallet(owner,second).balance()==0,"wrong recipient");
        require(MunicipalAdvance.issue(c,second,64).equals(new MunicipalAdvance.View(64,64,0,false)),"full advance");
        check(true);
        outcome="FRONTIER A1 SEED PASS worker="+worker+" second="+second+" advances=12+64 treasury=52";
    }

    private static void check(boolean pending) {
        var c=context();
        var book=SettlementPayroll.get(level);
        denied("duplicate",()->MunicipalAdvance.issue(c,worker,1));
        denied("duplicate full",()->MunicipalAdvance.issue(c,second,64));
        long cash=pending?52:0;
        require(SettlementService.balance(c)==cash && chest(CITY).countItem(item(SPUR).getItem())==cash
                && chest(CITY).countItem(item(COG).getItem())==0 && book.paidTotal(c.town().core())==128-cash,
                "physical and journal balances diverged");
        for (UUID npc:List.of(worker,second)) {
            var a=book.account(npc);
            var view=MunicipalAdvance.view(c,npc);
            int advance=npc.equals(worker)?12:64, paid=pending?advance:64;
            require(level.getEntity(npc)!=null && a.advancePending()==pending && a.paidTotal()==paid && a.owed()==0
                    && a.settledDay()==Math.floorDiv(level.getDayTime(),24000L)
                    && view.equals(new MunicipalAdvance.View(64,advance,64-paid,false))
                    && MunicipalLunch.wallet(owner,npc).balance()==paid,"contract "+npc+" "+a+" "+view);
        }
    }

    private static void resume() {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(WORK);
        level.players().add(owner);
        var town=context().town();
        for (var r:town.residents()) {
            long anchor=town.vacancy(r.vacancy()).work();
            if (anchor==WORK.asLong()) worker=r.npc();
            if (anchor==OTHER.asLong()) second=r.npc();
        }
        check(true);
        long day=Math.floorDiv(level.getDayTime(),24000L);
        StandCalendar.set(level,1100);
        require(Math.floorDiv(level.getDayTime(),24000L)==day+1,"next payroll day");
    }

    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            if (scenario.equals("seed")) seed();
            else {
                if (ticks==90) resume();
                if (ticks<170) return;
                check(false);
                outcome="FRONTIER A1 RESUME PASS worker="+worker+" second="+second+" payroll=52+0 wallets=64+64 treasury=0";
            }
        } catch(Throwable failure) {
            outcome="ASSERTFAIL A1 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        trace(outcome);
        ticks=-1;
        level.players().remove(owner);
        force(false);
    }
}
