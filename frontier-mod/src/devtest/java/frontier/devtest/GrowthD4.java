package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.util.HashMap;
import java.util.Set;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ServerLevelData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Continues the successful local kitchen world. No tier flags or readiness facts are injected. */
@EventBusSubscriber(modid="frontier_devtest")
public final class GrowthD4 {
    private static String mode, result="NOT_STARTED";
    private static int clock;
    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-d4-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"grow","resume"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=action;
            result="RUNNING";
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER D4 "+result),true);
            return 1;
        })));
    }

    private static void build() {
        var origin=context().core().postLayout().anchor();
        var matrix=BlockPalette.load(level);
        var kept=new HashMap<BlockPos,BlockState>();
        for (var cell:D0Project.cells(matrix,"I",0)) {
            var p=BlockPalette.at(origin,cell.pos());
            kept.put(p,level.getBlockState(p));
        }
        var palette=D0Project.read("/d0/local.json",Materials.Rules.class).sources();
        YardD2.install(level,origin,D0Project.cells(matrix,"II",0),palette,kept);
        require(kept.size()==170 && kept.entrySet().stream().allMatch(row->level.getBlockState(row.getKey()).equals(row.getValue())),
                "changed post I");
        var report=YardInspection.inspect(owner,CORE);
        require(report.valid(),"incomplete II "+report.defects().stream().limit(2).toList());
        var site=YardLand.preview(owner,CORE);
        require(site.clear(),site.summary());
    }

    private static void denied() {
        try {
            YardGrowth.approve(owner,CORE);
            throw new AssertionError("early growth");
        } catch (IllegalArgumentException | IllegalStateException expected) {
            require(YardLand.registered(level,CORE)==null && LandDevelopment.limit(context())==4096,"premature title");
        }
    }

    private static void trade() throws Exception {
        var core=context().core();
        long seed=CORE.asLong()^OWNER.getMostSignificantBits()^OWNER.getLeastSignificantBits();
        long time=level.getGameTime();
        for (int n=0;n<64 && !VisitorRules.ROLE_TRADER_BROKER.equals(
                VisitorRules.traderRole(seed,time/VisitorRules.DAY_TICKS));n++) time+=VisitorRules.DAY_TICKS;
        ((ServerLevelData)level.getLevelData()).setGameTime(time);
        core.setSchedule(time+48000,time+48000);
        require(VisitorLifecycle.manualTrader(owner,level,core)==VisitorLifecycle.ManualResult.SPAWNED,"broker");
        var npc=core.activeNpcs().getFirst();
        require(VisitorRules.ROLE_TRADER_BROKER.equals(npc.role()),"broker choice");
        var handle=EasyNpcBridge.find(npc.uuid(),level).handle();
        var merchant=(Merchant)Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC")
                .getMethod("getEasyNPCTradingData").invoke(handle.raw());
        near(npc.stallPos());
        var menu=new MerchantMenu(17,owner.getInventory(),merchant);
        merchant.setTradingPlayer(owner);
        try {
            SalesD3.take(menu,merchant,owner,0);
            near(CORE);
            require(core.soldCategories().equals(Set.of("metal")),"metal");
            denied();
            near(npc.stallPos());
            SalesD3.take(menu,merchant,owner,1);
        } finally { merchant.setTradingPlayer(null); }
        near(CORE);
        require(core.turnover()==2 && core.soldCategories().equals(Set.of("metal","wood")),"proof");
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) {
            owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
            level.players().add(owner);
            near(CORE);
            if (mode.equals("grow")) {
                require(context().core().turnover()==0 && YardLand.registered(level,CORE)==null,"not K4");
                build();
                denied();
                // Supply one additional day. The normal payroll tick must actually debit the first one.
                chest(KitchenK4Test.TILL).setItem(1,item(SPUR).copyWithCount(64));
                StandCalendar.set(level,1200);
                if (SettlementPayroll.get(level).paidTotal(CORE.asLong())==0
                        && SettlementPayroll.get(level).accounts(CORE.asLong()).getFirst().settledDay()>=level.getDayTime()/24000) {
                    StandCalendar.set(level,1300);
                    StandCalendar.set(level,1200);
                }
                return;
            }
        }
        if (mode.equals("grow")) {
            if (SettlementPayroll.get(level).paidTotal(CORE.asLong())==0) return;
            require(SettlementService.balance(context())==64,"payroll reserve");
            require(KitchenReadiness.inspect(owner,CORE).ready(),"kitchen "+KitchenReadiness.inspect(owner,CORE));
            trade();
            var id=YardGrowth.approve(owner,CORE);
            require(id.equals(YardGrowth.approve(owner,CORE)),"duplicate title");
        }
        var id=YardLand.registered(level,CORE);
        var core=context().core();
        require(id!=null && Territory.get(level).parcel(id).cells().size()==1521
                && LandDevelopment.limit(context())==16384 && core.turnover()==2
                && core.soldCategories().equals(Set.of("metal","wood")),"title and sales");
        var roof=core.postLayout().at(14,10,8);
        require(level.isEmptyBlock(roof),"vertical clearance");
        level.setBlock(roof,Blocks.STONE.defaultBlockState(),2);
        require(LandDevelopment.limit(context())==4096 && id.equals(YardLand.registered(level,CORE))
                && core.isActivePost(),"damage");
        level.setBlock(roof,Blocks.AIR.defaultBlockState(),2);
        require(LandDevelopment.limit(context())==16384,"repair");
        result=(mode.equals("grow")?"GROWN":"RESUMED")+" parcel="+id+" sales=2 paid="
                +SettlementPayroll.get(level).paidTotal(CORE.asLong())+" till="+SettlementService.balance(context())
                +" limit=16384 damage=4096 repair=16384";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            require(clock<600,"payroll timeout");
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable err) {
            result="ASSERTFAIL "+err;
            err.printStackTrace();
        }
        System.out.println("FRONTIER D4 "+result);
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
