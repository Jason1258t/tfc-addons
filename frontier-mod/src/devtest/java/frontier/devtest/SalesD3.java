package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.EasyNpcBridge;
import frontier.FactoriaCoreBlockEntity;
import frontier.VisitorLifecycle;
import frontier.VisitorRules;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Disposable server world. A second player takes real MerchantMenu results at the owner's market. */
@EventBusSubscriber(modid="frontier_devtest")
public final class SalesD3 {
    private static String scenario,outcome="D3 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-d3-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (scenario!=null || ticks!=0) return 0;
            scenario=action;
            outcome="D3 START "+action;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void take(MerchantMenu menu,Merchant merchant,ServerPlayer player,int slot) {
        var offer=merchant.getOffers().get(slot);
        int uses=offer.getUses();
        menu.getSlot(0).set(ItemStack.EMPTY);
        menu.getSlot(1).set(ItemStack.EMPTY);
        menu.setSelectionHint(slot);
        menu.getSlot(0).set(offer.getCostA().copy());
        if (!offer.getCostB().isEmpty()) menu.getSlot(1).set(offer.getCostB().copy());
        menu.slotsChanged(menu.getSlot(0).container);
        var result=menu.quickMoveStack(player,2);
        require(ItemStack.matches(result,offer.getResult()) && !menu.getSlot(0).hasItem()
                && !menu.getSlot(1).hasItem() && offer.getUses()==uses+1,"actual trade "+slot);
    }

    private static void seed() throws Exception {
        StandCalendar.set(level,1200);
        // Select a fixture owner for whom the normal current-day visit is a broker.
        UUID founder=null;
        for (int i=1;i<=128;i++) {
            var id=new UUID(11,i);
            long seed=CORE.asLong()^id.getMostSignificantBits()^id.getLeastSignificantBits();
            if (VisitorRules.traderRole(seed,level.getGameTime()/VisitorRules.DAY_TICKS).equals(VisitorRules.ROLE_TRADER_BROKER)) {
                founder=id;
                break;
            }
        }
        require(founder!=null,"broker fixture");
        owner=FakePlayerFactory.get(level,new GameProfile(founder,"SalesOwner"));
        near(CORE);
        for (var p:BlockPos.betweenClosed(BASE.below(),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(CORE);
        core.setTurnover(49);
        core.setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        require(core.soldCategories().isEmpty(),"old turnover");
        require(VisitorLifecycle.manualTrader(owner,level,core)==VisitorLifecycle.ManualResult.SPAWNED,"spawn broker");
        var npc=core.activeNpcs().getFirst();
        require(npc.role().equals(VisitorRules.ROLE_TRADER_BROKER),"wrong role");
        var customer=FakePlayerFactory.get(level,new GameProfile(new UUID(12,1),"SalesCustomer"));
        customer.setPos(Vec3.atBottomCenterOf(npc.stallPos().south()));
        var handle=EasyNpcBridge.find(npc.uuid(),level).handle();
        var merchant=(Merchant)Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC")
                .getMethod("getEasyNPCTradingData").invoke(handle.raw());
        require(merchant.getOffers().size()==6,"starting tier");
        var menu=new MerchantMenu(17,customer.getInventory(),merchant);
        merchant.setTradingPlayer(customer);
        try {
            take(menu,merchant,customer,4);
            require(core.turnover()==50 && core.soldCategories().isEmpty(),"bought cloth");
            take(menu,merchant,customer,0);
            take(menu,merchant,customer,0);
            require(core.turnover()==52 && core.soldCategories().equals(Set.of("metal")),"same category");
            // Negative fixture. A changed price still trades but supplies no progression evidence.
            var changed=merchant.getOffers().get(2);
            changed.setSpecialPriceDiff(1);
            take(menu,merchant,customer,2);
            changed.resetSpecialPriceDiff();
            require(core.turnover()==53 && core.soldCategories().equals(Set.of("metal")),"substituted cost");
            take(menu,merchant,customer,1);
            require(core.turnover()==54 && core.soldCategories().equals(Set.of("metal","wood")),"two categories");
        } finally {
            merchant.setTradingPlayer(null);
        }
        level.setBlock(npc.stallPos(),Blocks.AIR.defaultBlockState(),3);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (scenario==null || ticks<0) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (ticks==90 && scenario.equals("seed")) seed();
            var core=(FactoriaCoreBlockEntity)level.getBlockEntity(CORE);
            require(ticks<500,"retirement timeout");
            if (!core.activeNpcs().isEmpty()) return;
            require(core.turnover()==54 && core.soldCategories().equals(Set.of("metal","wood"))
                    && core.saveCustomOnly(level.registryAccess()).getList("TradeReceipts",10).isEmpty(),
                    "lost progression "+core.soldCategories());
            outcome="FRONTIER D3 "+(scenario.equals("seed")?"SEED":"RESUME")+" PASS categories=metal,wood deals=54 active=0";
        } catch(Throwable failure) {
            outcome="ASSERTFAIL D3 "+scenario+" "+failure;
            failure.printStackTrace();
        }
        System.out.println(outcome);
        ticks=-1;
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
