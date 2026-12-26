package frontier.client;

import frontier.FactoriaCoreMenu;
import frontier.Frontier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Клиентская регистрация экранов Frontier. */
@EventBusSubscriber(modid = Frontier.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class FrontierClient {
    private FrontierClient() {}

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(Frontier.FACTORIA_CORE_MENU.get(), FactoriaCoreScreen::new);
    }
}
