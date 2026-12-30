package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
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

    static void build() {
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

    // Exercise the same server reply and token as the owner's book. No client click or network is simulated.
    private static CompoundTag page(LandBook.Action action,UUID token) throws ReflectiveOperationException {
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                net.minecraft.server.level.ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var request=new LandBook.Request(owner.containerMenu.containerId,action,CORE,CORE,CORE,token,0,0);
        return (CompoundTag)method.invoke(null,owner,CORE,request);
    }

    private static void denied() throws ReflectiveOperationException {
        var review=page(LandBook.Action.YARD,LandBook.NONE);
        require(review.getBoolean("Success") && review.getInt("Issues")>0
                && !review.contains("GalleryToken") && !review.contains("Gallery"),"premature confirmation "+review.getString("Error"));
        reject(LandBook.NONE);
    }

    private static void reject(UUID token) throws ReflectiveOperationException {
        var answer=page(LandBook.Action.UPGRADE,token);
        require(!answer.getBoolean("Success") && YardLand.registered(level,CORE)==null
                && LandDevelopment.limit(context())==4096,"premature title");
    }

    private static UUID review() throws ReflectiveOperationException {
        var review=page(LandBook.Action.YARD,LandBook.NONE);
        require(review.getBoolean("Success") && review.hasUUID("GalleryToken") && !review.getBoolean("Registered")
                && review.getInt("Issues")==0 && YardLand.registered(level,CORE)==null,
                "gallery review "+review.getString("Error")+" "+review.getString("Message"));
        var cells=review.getLongArray("Gallery");
        var layout=context().core().postLayout();
        require(cells.length==8 && cells[0]==layout.at(6,1,10).asLong()
                && cells[1]==layout.at(10,1,10).asLong(),"gallery endpoints");
        for (int i=0;i<6;i++) require(cells[i+2]==layout.at(2*i+1,1,13).asLong(),"bin "+i);
        return review.getUUID("GalleryToken");
    }

    static void confirm() throws ReflectiveOperationException {
        reject(LandBook.NONE);
        var first=review();
        require(!first.equals(review()),"duplicate gallery token");
        reject(first);
        var changed=review();
        var bin=context().core().postLayout().at(9,1,13);
        chest(bin).setItem(0,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK,2));
        reject(changed);
        require(chest(bin).countItem(net.minecraft.world.item.Items.STICK)==2,"consent transferred stock");
        chest(bin).setItem(0,net.minecraft.world.item.ItemStack.EMPTY);
        reject(changed);
        var token=review();
        var accepted=page(LandBook.Action.UPGRADE,token);
        require(accepted.getBoolean("Success"),"gallery consent "+accepted.getString("Error"));
        var id=YardLand.registered(level,CORE);
        require(id!=null && !page(LandBook.Action.UPGRADE,token).getBoolean("Success")
                && id.equals(YardLand.registered(level,CORE)),"replay");
    }

    static void trade(net.minecraft.server.level.ServerPlayer secondSeller) throws Exception {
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
            require(core.soldCategories().equals(Set.of("metal")),"metal turnover="+core.turnover()
                    +" cost="+merchant.getOffers().getFirst().getItemCostA().components()
                    +" expected="+MarketCatalog.bundled().plan(npc.role(),0).createOffers().getFirst()
                            .getBaseCostA().getComponentsPatch().split().added());
            denied();
            near(npc.stallPos());
            if (secondSeller == owner) {
                SalesD3.take(menu,merchant,owner,1);
            } else {
                secondSeller.setPos(owner.position());
                merchant.setTradingPlayer(secondSeller);
                SalesD3.take(new MerchantMenu(18,secondSeller.getInventory(),merchant),merchant,secondSeller,1);
            }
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
            owner.containerMenu=new frontier.FactoriaCoreMenu(12,owner.getInventory(),CORE);
            if (mode.equals("grow")) {
                require(context().core().turnover()==0 && YardLand.registered(level,CORE)==null,"not K6");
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
            var kitchen=KitchenReadiness.orders(owner,CORE);
            require(kitchen.ready() && kitchen.sold()==2,"kitchen "+kitchen);
            trade(owner);
            confirm();
        }
        var id=YardLand.registered(level,CORE);
        var core=context().core();
        var registered=page(LandBook.Action.YARD,LandBook.NONE);
        require(id!=null && registered.getBoolean("Registered") && !registered.contains("Gallery")
                && !registered.contains("GalleryToken") && id.equals(YardGrowth.approve(owner,CORE,LandBook.NONE)),
                "registered yard requested consent twice");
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
                +" limit=16384 damage=4096 repair=16384 gallery=8";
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
        if (owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
