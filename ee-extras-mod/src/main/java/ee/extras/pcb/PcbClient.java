package ee.extras.pcb;

import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Регистрация клиентских экранов и пакетов редактора плат и программы L3. */
public final class PcbClient {
    private PcbClient() {}

    private static PcbProgramScreen program(int container) {
        var current = Minecraft.getInstance().screen;
        return current instanceof PcbProgramScreen screen && screen.containerId() == container ? screen : null;
    }

    static void programResult(PcbProgramPackets.CompileResult result) {
        var screen = program(result.container());
        if (screen != null) screen.onCompileResult(result.ok(), result.error(), result.errorLine());
    }

    static void cpuStatus(PcbProgramPackets.CpuStatus status) {
        var screen = program(status.container());
        if (screen != null) screen.onCpuStatus(status);
    }

    public static void register(IEventBus modBus) {
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) ->
                event.registerBlockEntityRenderer(PcbItems.CIRCUIT_BE.get(), context -> new PcbBoardRenderer()));
        modBus.addListener(PcbPartModels::register);
        modBus.addListener((RegisterMenuScreensEvent event) -> {
            event.register(PcbItems.EDITOR_MENU.get(), PcbEditorScreen::new);
            event.register(PcbItems.PROGRAM_MENU.get(), PcbProgramScreen::new);
        });
    }
}
