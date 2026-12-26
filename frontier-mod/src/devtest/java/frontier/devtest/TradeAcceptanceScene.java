package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.FactoriaCoreBlockEntity;
import frontier.MarketRules;
import frontier.VisitorLifecycle;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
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

/** Real MerchantMenu result take with Numismatics inputs, not a manually fired success callback. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class TradeAcceptanceScene {
    private static final String P = "de.markusbordihn.easynpc.";
    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-real-trade")) event.enqueueWork(() -> Scene.launch(TradeAcceptanceScene::start));
    }
    private static void start() {
        Scene scene = new Scene("frontier-real-trade").gui(false);
        scene.server("действительный трейдер и тестовый лот Numismatics", c -> {
            var core = FirstStepsTest.core(c.level());
            FirstStepsTest.verify(c.level(), core);
            scene.check("точный API и зарегистрированный listener", EasyNpcBridge.availability().available() && EasyNpcBridge.ensureTradeListener());
            core.setActiveNpcs(List.of());
            core.setOwnerOnPlacement(c.player());
            core.setManualTraderReadyAt(0);
            core.setSchedule(c.level().getGameTime()+48000, c.level().getGameTime()+24000);
            c.level().getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, c.server());
            c.level().setDayTime(1000);
            var zone = core.marketZone();
            for (BlockPos p : BlockPos.betweenClosed(zone.minX(), zone.y()+1, zone.minZ(), zone.maxX(), zone.y()+2, zone.maxZ()))
                if (c.level().getBlockState(p).is(Blocks.SNOW)) c.level().setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            if (VisitorLifecycle.manualTrader(c.player(), c.level(), core) != VisitorLifecycle.ManualResult.SPAWNED) throw new IllegalStateException("real trader spawn failed");
            var handle = EasyNpcBridge.find(core.activeNpcs().getFirst().uuid(), c.level()).handle();
            if (handle == null) throw new IllegalStateException("trader missing");
            try {
                Object raw = handle.raw();
                var easy = Class.forName(P+"entity.easynpc.EasyNPC");
                var tradeCap = Class.forName(P+"entity.easynpc.data.TradingDataCapable");
                var tradeData = easy.getMethod("getEasyNPCTradingData").invoke(raw);
                Merchant merchant = (Merchant) tradeData;
                var set = tradeCap.getMethod("getTradingDataSet").invoke(tradeData);
                var setClass = set.getClass();
                var tradingType = Class.forName(P+"data.trading.TradingType");
                Object custom = Enum.valueOf(tradingType.asSubclass(Enum.class), "CUSTOM");
                setClass.getMethod("setType", tradingType).invoke(set, custom);
                setClass.getMethod("setResetsEveryMin", int.class).invoke(set, 0);
                var dataType = Class.forName(P+"data.action.ActionDataType");
                var dataEntry = Class.forName(P+"data.action.ActionDataEntry");
                var dataSetClass = Class.forName(P+"data.action.ActionDataSet");
                Object actionType = Enum.valueOf(dataType.asSubclass(Enum.class), "CUSTOM");
                Object action = dataEntry.getConstructor(dataType, String.class).newInstance(actionType, "frontier:market_trade");
                Object actions = dataSetClass.getConstructor().newInstance();
                dataSetClass.getMethod("add", dataEntry).invoke(actions, action);
                setClass.getMethod("setOfferAction", int.class, dataSetClass).invoke(set, 0, actions);
                tradeCap.getMethod("setTradingDataSet", setClass).invoke(tradeData, set);
                Object actualSet = tradeCap.getMethod("getTradingDataSet").invoke(tradeData);
                Object actualActionSet = setClass.getMethod("getOfferAction", int.class).invoke(actualSet, 0);
                var actualActions = (List<?>) dataSetClass.getMethod("getOrderedEntries").invoke(actualActionSet);
                if (actualActions.size()!=1 || !dataEntry.getMethod("id").invoke(actualActions.getFirst()).equals(dataEntry.getMethod("id").invoke(action))
                        || !"frontier:market_trade".equals(dataEntry.getMethod("command").invoke(actualActions.getFirst())))
                    throw new IllegalStateException("real merchant marker missing or changed");
                scene.check("сохранён точный sole offer marker", true);
                var coin = BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:spur"));
                if (coin == Items.AIR) throw new IllegalStateException("missing spur");
                MerchantOffers offers = new MerchantOffers();
                offers.add(new MerchantOffer(new ItemCost(coin, 2), new ItemStack(Items.STICK, 1), 4, 0, 0));
                tradeCap.getMethod("setTradingOffers", MerchantOffers.class).invoke(tradeData, offers);
                if (merchant.getOffers().size() != 1 || merchant.getOffers().getFirst().getUses() != 0)
                    throw new IllegalStateException("real merchant has no fresh fixture offer: size="+merchant.getOffers().size());
                scene.check("реальный профиль CUSTOM и лот со свежим uses=0", true);
                merchant.setTradingPlayer(c.player());
                MerchantMenu menu = new MerchantMenu(13, c.player().getInventory(), merchant);
                core.setTurnover(49); // fixture baseline only; actual deals advance it below.
                menu.slotsChanged(menu.getSlot(0).container);
                scene.check("пустой ввод не создаёт сделку", menu.quickMoveStack(c.player(), 2).isEmpty() && core.turnover()==49);
                menu.getSlot(0).set(new ItemStack(coin, 6));
                menu.slotsChanged(menu.getSlot(0).container);
                if (!menu.getSlot(2).getItem().is(Items.STICK)) throw new IllegalStateException("merchant menu does not expose real output");
                scene.check("действительный результат лота", true);
                scene.check("первый реальный обмен потребил монеты, выдал товар, уровень 2", menu.quickMoveStack(c.player(), 2).is(Items.STICK)
                        && menu.getSlot(0).getItem().getCount()==4 && core.turnover()==50 && MarketRules.tradeLevel(core.turnover())==2);
                // Replay same actual use counter deliberately via official event dispatcher; not a deal.
                var eventType = Class.forName(P+"data.action.ActionEventType");
                var contextClass = Class.forName(P+"data.action.ActionContext");
                Object onTrade = Enum.valueOf(eventType.asSubclass(Enum.class), "ON_TRADE");
                Object context = contextClass.getMethod("of",eventType,net.minecraft.server.level.ServerPlayer.class).invoke(null,onTrade,c.player());
                context = contextClass.getMethod("withSourceId", ResourceLocation.class).invoke(context,ResourceLocation.parse("easy_npc:trading_offer/0"));
                Class.forName(P+"api.event.EasyNPCEventRegistry").getMethod("fireActionExecuted",easy,dataEntry,contextClass).invoke(null,raw,action,context);
                scene.check("повтор того же uses не считает сделку", core.turnover()==50);
                scene.check("вторая реальная сделка в том же тике учитывается", menu.quickMoveStack(c.player(),2).is(Items.STICK)
                        && menu.getSlot(0).getItem().getCount()==2 && core.turnover()==51);
                core.setTurnover(199);
                scene.check("реальная сделка на 200 даёт уровень 3", menu.quickMoveStack(c.player(),2).is(Items.STICK)
                        && menu.getSlot(0).getItem().isEmpty() && core.turnover()==200 && MarketRules.tradeLevel(core.turnover())==3);
                scene.check("после расходования денег нового результата нет", menu.quickMoveStack(c.player(),2).isEmpty() && core.turnover()==200);
                var saved = core.saveCustomOnly(c.level().registryAccess());
                scene.check("подтверждённый счётчик и watermark записаны в тот же NBT", saved.getLong("Turnover")==200 && saved.getList("TradeReceipts",10).size()==1
                        && saved.getList("TradeReceipts",10).getCompound(0).getInt("Uses")==3);
                merchant.setTradingPlayer(null);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException("Exact EasyNPC fixture API",e); }
        });
        scene.camera(5,5,0,7,0,35).ticks(20).shot("real-trade-market").ticks(60);
        scene.start();
    }
}
