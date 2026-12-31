package tfc.destroy.extras.air;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import tfc.destroy.extras.DestroyExtras;

public final class AirCollector {
    public static final DeferredBlock<AirCollectorBlock> BLOCK = DestroyExtras.BLOCKS.register("air_collector",
        () -> new AirCollectorBlock(BlockBehaviour.Properties.of().strength(3).requiresCorrectToolForDrops()
            .noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> ITEM = DestroyExtras.ITEMS.register("air_collector",
        () -> new BlockItem(BLOCK.get(), new Item.Properties().stacksTo(1)));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AirCollectorEntity>> ENTITY =
        DestroyExtras.BLOCK_ENTITIES.register("air_collector",
            () -> BlockEntityType.Builder.of(AirCollectorEntity::new, BLOCK.get()).build(null));

    private AirCollector() {}

    public static void register(IEventBus bus) {
        bus.addListener(AirCollector::capabilities);
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ENTITY.get(), AirCollectorEntity::port);
    }

    public static void addToTab(BuildCreativeModeTabContentsEvent event) {
        event.accept(ITEM.get());
    }
}
