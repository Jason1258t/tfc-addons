package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.Frontier;
import frontier.MarketCatalog;
import frontier.VisitorLifecycle;
import frontier.VisitorRules;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** Actual catalogue spawn and two genuine directions; no injected offers or success callbacks. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class MarketCatalogAcceptanceScene {
    private static UUID first;
    private static final String P="de.markusbordihn.easynpc.";
    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if(Scene.requested("frontier-catalog-acceptance")) event.enqueueWork(()->Scene.launch(MarketCatalogAcceptanceScene::start));
    }
    private static void start() {
        Scene scene=new Scene("frontier-catalog-acceptance").gui(false);
        scene.server("actual catalog registry and pre-existing market",c->{
            var core=FirstStepsTest.core(c.level()); FirstStepsTest.verify(c.level(),core);
            var catalog=MarketCatalog.bundled(); catalog.verifyLiveStacks();
            scene.check("all 16 exact IDs and stack maximums in actual pack registry",true);
            for(long deals:new long[]{0,50,200}) {
                int expected=6+(deals>=50?1:0)+(deals>=200?1:0);
                for(String role:List.of(VisitorRules.ROLE_TRADER_SUPPLIER,VisitorRules.ROLE_TRADER_BROKER)) {
                    var plan=catalog.plan(role,deals);
                    scene.check("actual construction "+role+" deals="+deals,plan.createOffers().size()==expected);
                }
            }
            core.setActiveNpcs(List.of()); core.setOwnerOnPlacement(c.player()); core.setTurnover(0);
            core.setManualTraderReadyAt(0); core.setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+24000);
            c.level().getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,c.server()); c.level().setDayTime(1000);
            var zone=core.marketZone();
            for(BlockPos p:BlockPos.betweenClosed(zone.minX(),zone.y()+1,zone.minZ(),zone.maxX(),zone.y()+2,zone.maxZ()))
                if(c.level().getBlockState(p).is(Blocks.SNOW))c.level().setBlock(p,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);
            var result=VisitorLifecycle.manualTrader(c.player(),c.level(),core);
            if(result!=VisitorLifecycle.ManualResult.SPAWNED)throw new IllegalStateException("catalog visitor failed "+result);
            var npc=core.activeNpcs().getFirst(); first=npc.uuid();
            var plan=catalog.plan(npc.role(),0);
            var handle=EasyNpcBridge.find(first,c.level()).handle();
            if(handle==null)throw new IllegalStateException("actual visitor missing");
            try {
                Object raw=handle.raw();
                Class<?> easy=Class.forName(P+"entity.easynpc.EasyNPC"), tradingCap=Class.forName(P+"entity.easynpc.data.TradingDataCapable");
                Object trading=easy.getMethod("getEasyNPCTradingData").invoke(raw);
                var merchant=(Merchant)trading;
                scene.check("actual new visitor has six real finite catalogue lots",merchant.getOffers().size()==6);
                var set=tradingCap.getMethod("getTradingDataSet").invoke(trading);
                scene.check("actual offer reset disabled",Integer.valueOf(0).equals(set.getClass().getMethod("getResetsEveryMin").invoke(set)));
                int sale=-1,buyback=-1;
                for(int i=0;i<plan.lots().size();i++){
                    if(plan.lots().get(i).buyback()&&buyback<0)buyback=i;
                    if(!plan.lots().get(i).buyback()&&sale<0)sale=i;
                }
                if(sale<0||buyback<0)throw new IllegalStateException("role lacks both directions");
                merchant.setTradingPlayer(c.player());
                MerchantMenu menu=new MerchantMenu(17,c.player().getInventory(),merchant);
                actualDeal(scene,menu,merchant,c.player(),sale);
                scene.check("player buy is counted once",core.turnover()==1);
                actualDeal(scene,menu,merchant,c.player(),buyback);
                scene.check("player sell for one bounded coin stack is counted once",core.turnover()==2);
                int remaining=merchant.getOffers().get(sale).getMaxUses()-merchant.getOffers().get(sale).getUses();
                for(int count=0;count<remaining;count++)actualDeal(scene,menu,merchant,c.player(),sale);
                var depleted=merchant.getOffers().get(sale); long sold=core.turnover();
                fill(menu,depleted,sale);
                scene.check("depleted lot rejects another actual take",menu.quickMoveStack(c.player(),2).isEmpty()&&core.turnover()==sold);
                menu.getSlot(0).set(ItemStack.EMPTY);menu.getSlot(1).set(ItemStack.EMPTY);
                merchant.setTradingPlayer(null);
                // Actual Easy NPC persistence codec and actual restoration function, no new visitor.
                CompoundTag saved=new CompoundTag();
                tradingCap.getMethod("addAdditionalTradingData",CompoundTag.class,HolderLookup.Provider.class).invoke(trading,saved,c.level().registryAccess());
                var decoded=MerchantOffers.CODEC.parse(c.level().registryAccess().createSerializationContext(NbtOps.INSTANCE),saved.get("Offers")).getOrThrow();
                scene.check("actual Easy NPC persists depletion and marker settings",decoded.size()==6&&decoded.get(sale).getUses()==depleted.getMaxUses()&&saved.contains("TradingData"));
                tradingCap.getMethod("readAdditionalTradingData",CompoundTag.class,HolderLookup.Provider.class).invoke(trading,saved,c.level().registryAccess());
                scene.check("actual restore retains depleted uses",merchant.getOffers().size()==6&&merchant.getOffers().get(sale).isOutOfStock());
                core.setTurnover(200); // fixture threshold increase; does not inject payment or new stock.
                scene.check("tier increase does not restock existing visit",merchant.getOffers().size()==6&&merchant.getOffers().get(sale).isOutOfStock());
            }catch(ReflectiveOperationException e){throw new IllegalStateException("exact Easy NPC runtime API",e);}
        });
        scene.camera(5,5,0,7,0,35).ticks(20).shot("tier-zero-market");
        scene.server("retire first visit",c->{var core=FirstStepsTest.core(c.level());var npc=core.activeNpcs().stream().filter(n->n.uuid().equals(first)).findFirst().orElseThrow();c.level().setBlock(npc.stallPos(),Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);});
        scene.until("first visitor retired",600,()->{var level=net.minecraft.client.Minecraft.getInstance().level;return level!=null&&level.getBlockEntity(scene.origin().above(5)) instanceof frontier.FactoriaCoreBlockEntity core&&core.activeNpcs().isEmpty();});
        scene.server("new unique tier-two visit",c->{
            var core=FirstStepsTest.core(c.level()); core.setManualTraderReadyAt(0); // isolated fixture, not reset production rule.
            if(VisitorLifecycle.manualTrader(c.player(),c.level(),core)!=VisitorLifecycle.ManualResult.SPAWNED)throw new IllegalStateException("new visitor failed");
            var npc=core.activeNpcs().getFirst();
            var handle=EasyNpcBridge.find(npc.uuid(),c.level()).handle();
            try {
                var merchant=(Merchant)Class.forName(P+"entity.easynpc.EasyNPC").getMethod("getEasyNPCTradingData").invoke(handle.raw());
                scene.check("new distinct UUID restores stock and captures tier 2",!npc.uuid().equals(first)&&merchant.getOffers().size()==8&&merchant.getOffers().stream().allMatch(o->o.getUses()==0));
            }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
        });
        scene.ticks(20).shot("new-tier-two-market").ticks(60);scene.start();
    }
    private static void fill(MerchantMenu menu,MerchantOffer offer,int index){
        menu.getSlot(0).set(ItemStack.EMPTY);menu.getSlot(1).set(ItemStack.EMPTY);menu.setSelectionHint(index);
        menu.getSlot(0).set(offer.getCostA().copy());if(!offer.getCostB().isEmpty())menu.getSlot(1).set(offer.getCostB().copy());
        menu.slotsChanged(menu.getSlot(0).container);
    }
    private static void actualDeal(Scene scene,MerchantMenu menu,Merchant merchant,net.minecraft.server.level.ServerPlayer player,int index){
        var offer=merchant.getOffers().get(index);int before=offer.getUses();fill(menu,offer,index);
        var result=menu.quickMoveStack(player,2);
        if(!ItemStack.matches(result,offer.getResult())||menu.getSlot(0).hasItem()||menu.getSlot(1).hasItem()||merchant.getOffers().get(index).getUses()!=before+1)
            throw new IllegalStateException("actual offer payment/result/uses mismatch index="+index);
        scene.check("real payment/result/uses slot "+index,true);
    }
}
