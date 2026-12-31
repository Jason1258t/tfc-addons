package tfcstudio.goingnuclearextras;

import com.simibubi.create.api.behaviour.display.DisplaySource;
import com.simibubi.create.api.registry.CreateRegistries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(GoingNuclearExtras.ID)
public final class GoingNuclearExtras {
    public static final String ID = "going_nuclear_extras";
    private static final ResourceLocation DESK = ResourceLocation.fromNamespaceAndPath("goingnuclear", "control_desk");
    private static final DeferredRegister<DisplaySource> DISPLAY_SOURCES = DeferredRegister.create(CreateRegistries.DISPLAY_SOURCE, ID);
    private static final DeferredHolder<DisplaySource, DeskDisplaySource> DESK_STATUS =
        DISPLAY_SOURCES.register("desk_snapshot", DeskDisplaySource::new);

    public GoingNuclearExtras(IEventBus modBus) {
        DISPLAY_SOURCES.register(modBus);
        modBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(() -> {
            // Не регистрировать источник на отсутствующий блок / запасной AIR.
            if (BuiltInRegistries.BLOCK.containsKey(DESK))
                DisplaySource.BY_BLOCK.add(BuiltInRegistries.BLOCK.get(DESK), DESK_STATUS.get());
        }));
        NeoForge.EVENT_BUS.addListener(GoingNuclearExtras::addGameLabel);
    }

    private static void addGameLabel(ItemTooltipEvent event) {
        if (event.getItemStack().isEmpty()) return;
        var id = BuiltInRegistries.ITEM.getKey(event.getItemStack().getItem());
        if (id == null) return;
        GameMaterialTable.find(id.toString()).ifPresent(label ->
            event.getToolTip().add(Component.translatable(label.translationKey())));
    }
}
