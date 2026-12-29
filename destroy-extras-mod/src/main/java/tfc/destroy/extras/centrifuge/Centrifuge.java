package tfc.destroy.extras.centrifuge;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import tfc.destroy.extras.DestroyExtras;

public final class Centrifuge {
    public static final DeferredBlock<CentrifugeBlock> BLOCK = DestroyExtras.BLOCKS.register("centrifuge",
        () -> new CentrifugeBlock(BlockBehaviour.Properties.of().strength(3).requiresCorrectToolForDrops()
            .noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> ITEM = DestroyExtras.ITEMS.register("centrifuge",
        () -> new BlockItem(BLOCK.get(), new Item.Properties().stacksTo(1)) {
            @Override
            public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                super.appendHoverText(stack, context, tooltip, flag);
                tooltip.add(Component.translatable("tooltip.destroy_extras.centrifuge.drive"));
                tooltip.add(Component.translatable("tooltip.destroy_extras.centrifuge.ports"));
            }
        });
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CentrifugeBlockEntity>> ENTITY =
        DestroyExtras.BLOCK_ENTITIES.register("centrifuge",
            () -> BlockEntityType.Builder.of(CentrifugeBlockEntity::new, BLOCK.get()).build(null));

    private Centrifuge() {}

    public static void register(IEventBus bus) {
        bus.addListener(Centrifuge::capabilities);
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ENTITY.get(), CentrifugeBlockEntity::port);
    }
}
