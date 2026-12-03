package frontier.devtest;

import frontier.FactoriaCoreBlockEntity;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** Клиент входит в мир, уже построенный и сохранённый сервером; проверяет оба пути синхронизации. */
@EventBusSubscriber(modid = "frontier_devtest", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class FirstStepsScene {
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        // Быстрый вход в сохранённый мир пропускает титульный экран.
        if (Scene.requested("frontier-first-steps")) event.enqueueWork(() -> Scene.launch(FirstStepsScene::start));
    }

    private static void start() {
        Scene scene = new Scene("frontier-first-steps").gui(false);
        scene.server("мир после настоящего рестарта", c -> {
            scene.check("сцена запущена на сохранённом мире", Scene.inWorld());
            FirstStepsTest.verify(c.level(), FirstStepsTest.core(c.level()));
            scene.note("владелец " + FirstStepsTest.core(c.level()).owner() + "; оборот 37; площадь 6×6; одна тестовая запись NPC, сущностей NPC нет");
        });
        scene.camera(0, 5.2, 0, 9, -25, 18);
        scene.until("начальные данные ядра пришли клиенту", 600, () -> initial(clientCore(scene)));
        scene.shot("factoria-after-restart");
        scene.server("изменить все данные на сервере без повторного входа", c -> {
            var core = FirstStepsTest.core(c.level());
            core.setMarketZone(null);
            core.setActiveNpcs(List.of());
            core.setTurnover(38);
            core.setSchedule(49000, 13000);
        });
        scene.until("клиент получил обновления площади, NPC, оборота и расписания", 200, () -> {
            var core = clientCore(scene);
            return core != null && core.marketZone() == null && core.activeNpcs().isEmpty() && core.turnover() == 38
                    && core.nextTraderAt() == 49000 && core.nextGuestAt() == 13000;
        });
        scene.client("клиент не может менять данные напрямую", () -> {
            boolean refused = false;
            try {
                clientCore(scene).setTurnover(999);
            } catch (IllegalStateException expected) {
                refused = true;
            }
            scene.check("клиентская мутация отклонена", refused);
        });
        scene.server("восстановить доказательные данные", c -> {
            var core = FirstStepsTest.core(c.level());
            BlockPos pos = core.getBlockPos();
            core.setMarketZone(FirstStepsTest.zone(pos));
            core.setActiveNpcs(List.of(new FactoriaCoreBlockEntity.ActiveNpc(FirstStepsTest.NPC, "trader_supplier", 100,
                    24000, pos.offset(5, -1, 0))));
            core.setTurnover(37);
            core.setSchedule(48000, 12000);
        });
        scene.until("клиент получил восстановленные данные", 200, () -> initial(clientCore(scene)));
        scene.camera(2, 4.8, 0, 10, 155, 22).shot("factoria-and-stall");
        scene.start();
    }

    private static FactoriaCoreBlockEntity clientCore(Scene scene) {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(scene.origin().above(5)) instanceof FactoriaCoreBlockEntity core ? core : null;
    }

    private static boolean initial(FactoriaCoreBlockEntity core) {
        return core != null && FirstStepsTest.OWNER.equals(core.owner()) && FirstStepsTest.zone(core.getBlockPos()).equals(core.marketZone())
                && core.activeNpcs().equals(List.of(new FactoriaCoreBlockEntity.ActiveNpc(FirstStepsTest.NPC, "trader_supplier", 100,
                        24000, core.getBlockPos().offset(5, -1, 0))))
                && core.turnover() == 37 && core.nextTraderAt() == 48000 && core.nextGuestAt() == 12000;
    }
}
