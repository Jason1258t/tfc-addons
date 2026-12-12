package ee.extras.computer;

import ee.extras.EeExtras;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import dan200.computercraft.api.peripheral.PeripheralCapability;

/** Регистрация порта CC: Tweaked — блок, предмет, блок-сущность и способность периферии.
 * Загружается только при наличии ComputerCraft (через рефлексию из EeExtras). */
public final class PcbCcPortRegistration {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(EeExtras.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(EeExtras.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(net.minecraft.core.registries.Registries.BLOCK_ENTITY_TYPE, EeExtras.MOD_ID);

    public static final DeferredBlock<PcbCcPortBlock> PCB_CC_PORT_BLOCK =
            BLOCKS.register("pcb_cc_port", () -> new PcbCcPortBlock());
    public static final DeferredItem<BlockItem> PCB_CC_PORT_ITEM =
            ITEMS.registerSimpleBlockItem(PCB_CC_PORT_BLOCK);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PcbCcPortBlockEntity>> PCB_CC_PORT_BE =
            BLOCK_ENTITIES.register("pcb_cc_port", () -> BlockEntityType.Builder
                    .of(PcbCcPortBlockEntity::new, PCB_CC_PORT_BLOCK.get()).build(null));

    private PcbCcPortRegistration() {}

    public static void init(net.neoforged.bus.api.IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        PcbCcPortBlock.BE_TYPE = PCB_CC_PORT_BE.get();
    }

    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(PeripheralCapability.get(), PCB_CC_PORT_BE.get(),
                (be, side) -> be == null ? null : new PcbCcPortPeripheral((PcbCcPortBlockEntity) be));
    }

    public static void addToTab(BuildCreativeModeTabContentsEvent event) {
        event.accept(PCB_CC_PORT_ITEM.get());
    }
}
