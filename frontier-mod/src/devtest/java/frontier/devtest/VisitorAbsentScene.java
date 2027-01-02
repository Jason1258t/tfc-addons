package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.Frontier;
import frontier.MarketStallBlock;
import frontier.MarketStallRegistry;
import frontier.VisitorIdentity;
import frontier.VisitorLifecycle;
import frontier.VisitorRecoveryRegistry;
import java.util.UUID;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** S10: реальный профиль без обеих интеграций; тестовая запись не изображает существующего NPC. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class VisitorAbsentScene {
    private static VisitorIdentity id;
    private static BlockPos stall;
    private static long turnover;
    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-visitor-absent")) event.enqueueWork(() -> Scene.launch(VisitorAbsentScene::start));
    }
    private static void start() {
        Scene scene = new Scene("frontier-visitor-absent").gui(false);
        scene.server("реальный профиль без обеих интеграций и штатная площадка", c -> {
            var core = FirstStepsTest.core(c.level());
            FirstStepsTest.verify(c.level(), core);
            var gate = EasyNpcBridge.availability();
            scene.check("оба внешних мода действительно отсутствуют", !gate.available() && !gate.easyNpcPresent() && !gate.numismaticsPresent());
            core.setOwnerOnPlacement(c.player());
            turnover = core.turnover();
            var saved = core.activeNpcs().getFirst();
            // Синтетическая pending-запись моделирует недоступную интеграцию, а не NPC настоящего мира.
            id = new VisitorIdentity(UUID.fromString("9ef994c1-c68e-406b-9d43-96bf44d6f04e"), core.owner(), c.level().dimension().location().toString(), core.getBlockPos());
            var zone = core.marketZone();
            stall = new BlockPos(zone.maxX(), zone.y() + 1, zone.maxZ());
            if (!c.level().getBlockState(stall).isAir() && !c.level().getBlockState(stall).is(net.minecraft.world.level.block.Blocks.SNOW)) throw new IllegalStateException("test stall not empty");
            c.level().setBlock(stall, Frontier.MARKET_STALL.get().defaultBlockState().setValue(MarketStallBlock.SYSTEM, true), Block.UPDATE_ALL);
            core.setActiveNpcs(List.of(saved, new frontier.FactoriaCoreBlockEntity.ActiveNpc(id.npc(), "trader_supplier", c.level().getGameTime(), c.level().getGameTime()+24000, stall)));
            VisitorRecoveryRegistry.get(c.level()).begin(id, stall);
            VisitorRecoveryRegistry.get(c.level()).markRetiring(id);
            MarketStallRegistry.get(c.level()).claim(id.core(), id.owner(), id.npc(), stall, id.dimension());
            core.setSchedule(c.level().getGameTime(), c.level().getGameTime());
            scene.check("вызов явно отказан как UNAVAILABLE", VisitorLifecycle.manualTrader(c.player(), c.level(), core) == VisitorLifecycle.ManualResult.UNAVAILABLE);
        });
        scene.ticks(80);
        scene.server("данные удержаны после четырёх тиков рынка", c -> {
            var core = FirstStepsTest.core(c.level());
            scene.check("активные записи сохранены без фиктивного спавна", core.activeNpcs().size() == 2 && c.level().getEntity(id.npc()) == null);
            scene.check("оборот и зона не изменены", core.turnover() == turnover && core.marketZone() != null && core.isFormed());
            scene.check("pending-журнал и системная лавка не удалены", VisitorRecoveryRegistry.get(c.level()).get(id.npc()).retiring()
                    && MarketStallRegistry.get(c.level()).claimForNpc(id.npc()) != null
                    && c.level().getBlockState(stall).getValue(MarketStallBlock.SYSTEM));
        });
        scene.camera(5, 5, 0, 7, 0, 35).ticks(20).shot("unavailable-retained-market").ticks(60);
        scene.start();
    }
}
