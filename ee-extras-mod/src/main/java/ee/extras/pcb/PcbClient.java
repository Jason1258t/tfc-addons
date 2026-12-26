package ee.extras.pcb;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Регистрация клиентских экранов и пакетов редактора плат и программы L3. */
public final class PcbClient {
    private PcbClient() {}

    public static void register(IEventBus modBus) {
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) ->
                event.registerBlockEntityRenderer(PcbItems.CIRCUIT_BE.get(), context -> new PcbBoardRenderer()));
        modBus.addListener(PcbPartModels::register);
        modBus.addListener((RegisterMenuScreensEvent event) -> {
            event.register(PcbItems.EDITOR_MENU.get(), PcbEditorScreen::new);
            event.register(PcbItems.PROGRAM_MENU.get(), PcbProgramScreen::new);
        });
        modBus.addListener((RegisterPayloadHandlersEvent event) -> PcbProgramPackets.registerClientHandlers(event));
    }
}
