package tfc.destroy.extras.cold;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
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

public final class Refrigerator {
    public static final DeferredBlock<RefrigeratorBlock> BLOCK = DestroyExtras.BLOCKS.register("refrigerator",
        () -> new RefrigeratorBlock(BlockBehaviour.Properties.of().strength(3).requiresCorrectToolForDrops()
            .noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> ITEM = DestroyExtras.ITEMS.register("refrigerator",
        () -> new BlockItem(BLOCK.get(), new Item.Properties()) {
            @Override
            public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                super.appendHoverText(stack, context, tooltip, flag);
                tooltip.add(Component.translatable("tooltip.destroy_extras.refrigerator"));
            }
        });
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RefrigeratorBlockEntity>> ENTITY =
        DestroyExtras.BLOCK_ENTITIES.register("refrigerator",
            () -> BlockEntityType.Builder.of(RefrigeratorBlockEntity::new, BLOCK.get()).build(null));

    private Refrigerator() {}

    public static void register(IEventBus bus) {
        bus.addListener(Refrigerator::capabilities);
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ENTITY.get(), RefrigeratorBlockEntity::port);
    }

    public static void addToTab(BuildCreativeModeTabContentsEvent event) {
        event.accept(ITEM.get());
    }
}
