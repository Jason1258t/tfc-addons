package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.FactoriaCoreBlockEntity;
import frontier.Frontier;
import frontier.MarketStallBlock;
import frontier.MarketStallRegistry;
import frontier.VisitorIdentity;
import frontier.VisitorLifecycle;
import frontier.VisitorRecoveryRegistry;
import frontier.VisitorRules;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

/** Живая проверка кандидатов NPC на одноразовой копии мира; не тест торговли/денежного оборота. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class VisitorAcceptanceScene {
    private static int frames;
    private static UUID traderId, guestId;
    private static VisitorIdentity traderIdentity, guestIdentity;

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-visitor-acceptance")) {
            event.enqueueWork(() -> Scene.launch(VisitorAcceptanceScene::start));
        }
    }

    private static void start() {
        Scene scene = new Scene("frontier-visitor-acceptance").gui(false);
        NeoForge.EVENT_BUS.addListener(VisitorAcceptanceScene::frame);
        scene.server("подготовка доказательного сохранённого мира", c -> {
            var core = FirstStepsTest.core(c.level());
            FirstStepsTest.verify(c.level(), core);
            scene.check("обе интеграции и точный API загружены", EasyNpcBridge.availability().available());
            // Старый синтетический UUID S1–S3 был только NBT fixture; реальную сущность не трогаем.
            scene.check("только ожидаемая фикстура", core.activeNpcs().size() == 1
                    && core.activeNpcs().getFirst().uuid().equals(FirstStepsTest.NPC));
            core.setActiveNpcs(List.of());
            core.setOwnerOnPlacement(c.player());
            core.setTurnover(0);
            StandCalendar.set(c.level(), 6000);
            c.player().removeAllEffects();
            core.setManualTraderReadyAt(0);
            var zone = core.marketZone();
            // Приёмка на чистой площадке, не удаляем пользовательскую лавку из сохранённого мира.
            for (BlockPos p : BlockPos.betweenClosed(zone.minX(), zone.y() + 1, zone.minZ(),
                    zone.maxX(), zone.y() + 2, zone.maxZ())) {
                if (c.level().getBlockState(p).is(Blocks.SNOW)) c.level().setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
            core.setSchedule(c.level().getGameTime() + 48000, c.level().getGameTime() + 24000);
        });
        scene.camera(5, 5, 0, 7, 0, 35);
        scene.server("ручной штатный вызов торговца и отказ дубля", c -> {
            var core = FirstStepsTest.core(c.level());
            scene.check("после загрузки камеры на рынке день", !VisitorRules.isNight(c.level().getDayTime()));
            var result = VisitorLifecycle.manualTrader(c.player(), c.level(), core);
            if (result != VisitorLifecycle.ManualResult.SPAWNED) throw new IllegalStateException("Нет реального торговца: " + result);
            var record = core.activeNpcs().getFirst();
            traderId = record.uuid();
            traderIdentity = new VisitorIdentity(traderId, core.owner(), c.level().dimension().location().toString(), core.getBlockPos());
            var actual = EasyNpcBridge.find(traderId, c.level());
            scene.check("найден настоящий маркированный Easy NPC", actual.ok() && actual.handle() != null
                    && EasyNpcBridge.owned(traderIdentity, c.level(), actual.handle()));
            scene.check("системная лавка и журнал визита", record.stallPos() != null
                    && c.level().getBlockState(record.stallPos()).is(Frontier.MARKET_STALL.get())
                    && c.level().getBlockState(record.stallPos()).getValue(MarketStallBlock.SYSTEM)
                    && VisitorRecoveryRegistry.get(c.level()).get(traderId) != null);
            scene.check("повторный вызов не дублирует визит",
                    VisitorLifecycle.manualTrader(c.player(), c.level(), core) == VisitorLifecycle.ManualResult.COOLDOWN
                            && core.activeNpcs().size() == 1);
            core.setSchedule(c.level().getGameTime() + 48000, c.level().getGameTime());
        });
        scene.until("клиент получил торговца и гостя штатного расписания", 600, () -> {
            var core = clientCore(scene);
            return core != null && core.activeNpcs().size() == 2
                    && core.activeNpcs().stream().anyMatch(npc -> VisitorRules.isGuest(npc.role()));
        });
        scene.server("гость существует, реестр хранит независимый визит", c -> {
            var core = FirstStepsTest.core(c.level());
            var guest = core.activeNpcs().stream().filter(npc -> VisitorRules.isGuest(npc.role())).findFirst().orElseThrow();
            guestId = guest.uuid();
            guestIdentity = new VisitorIdentity(guestId, core.owner(), c.level().dimension().location().toString(), core.getBlockPos());
            var actual = EasyNpcBridge.find(guestId, c.level());
            scene.check("настоящий маркированный гость", actual.ok() && actual.handle() != null
                    && EasyNpcBridge.owned(guestIdentity, c.level(), actual.handle()));
            scene.check("гость не получил торговую лавку", guest.stallPos() == null
                    && MarketStallRegistry.get(c.level()).claimForNpc(guestId) == null
                    && VisitorRecoveryRegistry.get(c.level()).get(guestId) != null);
        });
        scene.client("начать отсчёт кадров рынка", () -> frames = 0);
        scene.until("две сущности в четырёх клиентских кадрах", 600, () -> frames >= 4);
        scene.shot("real-market-visitors");
        scene.server("сломать системную лавку, не пользовательскую", c -> {
            var core = FirstStepsTest.core(c.level());
            var record = core.activeNpcs().stream().filter(npc -> npc.uuid().equals(traderId)).findFirst().orElseThrow();
            c.level().setBlock(record.stallPos(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        });
        scene.until("торговец ушёл, гость остался", 600, () -> {
            var core = clientCore(scene);
            return core != null && core.activeNpcs().size() == 1 && core.activeNpcs().getFirst().uuid().equals(guestId);
        });
        scene.server("проверить завершение торговца и сбросить рынок", c -> {
            var core = FirstStepsTest.core(c.level());
            scene.check("торговец не загружен и tombstone подтверждён", EasyNpcBridge.find(traderId, c.level()).handle() == null
                    && EasyNpcBridge.retire(traderIdentity, c.level()));
            scene.check("claim торговца освобождён", MarketStallRegistry.get(c.level()).claimForNpc(traderId) == null
                    && VisitorRecoveryRegistry.get(c.level()).get(traderId) == null);
            core.setMarketZone(null);
        });
        scene.until("гость ушёл после сброса рынка", 600, () -> {
            var core = clientCore(scene);
            return core != null && core.marketZone() == null && core.activeNpcs().isEmpty();
        });
        scene.server("проверить guest tombstone и исходную пользовательскую лавку", c -> {
            var core = FirstStepsTest.core(c.level());
            BlockPos playerStall = core.getBlockPos().offset(5, -1, 0);
            var state = c.level().getBlockState(playerStall);
            scene.check("пользовательская лавка сохранена", state.is(Frontier.MARKET_STALL.get())
                    && !state.getValue(MarketStallBlock.SYSTEM));
            scene.check("гость завершён, журнал и сущность очищены", EasyNpcBridge.find(guestId, c.level()).handle() == null
                    && EasyNpcBridge.retire(guestIdentity, c.level())
                    && VisitorRecoveryRegistry.get(c.level()).get(guestId) == null);
        });
        scene.ticks(20).shot("market-retired-player-stall").ticks(60);
        scene.start();
    }

    private static void frame(RenderFrameEvent.Post event) {
        var level = Minecraft.getInstance().level;
        if (level == null || traderId == null || guestId == null) return;
        boolean trader = false, guest = false;
        for (var entity : level.entitiesForRendering()) {
            trader |= entity.getUUID().equals(traderId);
            guest |= entity.getUUID().equals(guestId);
        }
        frames = trader && guest ? frames + 1 : 0;
    }

    private static FactoriaCoreBlockEntity clientCore(Scene scene) {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(scene.origin().above(5)) instanceof FactoriaCoreBlockEntity core ? core : null;
    }
}
