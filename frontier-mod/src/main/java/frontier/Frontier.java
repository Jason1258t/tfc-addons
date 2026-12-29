package frontier;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Фактория и визуальная основа рыночной площади для сборки TFC Studio. */
@Mod(Frontier.MOD_ID)
public class Frontier {
    public static final String MOD_ID = "frontier";
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,
            MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, MOD_ID);


    public static final DeferredBlock<FormedBlock> FACTORIA_FRAME = BLOCKS.register("factoria_frame",
            () -> new FormedBlock.Frame(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0f, 3.0f)
                    .sound(SoundType.WOOD)));
    public static final DeferredBlock<FormedBlock> FACTORIA_ROOF = BLOCKS.register("factoria_roof",
            () -> new FormedBlock.Roof(BlockBehaviour.Properties.of().mapColor(MapColor.WOOL).strength(0.8f)
                    .sound(SoundType.WOOL)));
    public static final DeferredBlock<FactoriaCoreBlock> FACTORIA_CORE = BLOCKS.register("factoria_core",
            () -> new FactoriaCoreBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f, 4.0f)
                    .sound(SoundType.WOOD)));
    public static final DeferredBlock<MarketStallBlock> MARKET_STALL = BLOCKS.register("market_stall",
            () -> new MarketStallBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(1.5f, 2.0f)
                    .noOcclusion().sound(SoundType.WOOD)));

    public static final DeferredBlock<MailboxBlock> MAILBOX = BLOCKS.register("mailbox",
            () -> new MailboxBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f,1200f)
                    .sound(SoundType.WOOD).pushReaction(PushReaction.BLOCK).noOcclusion()));
    public static final DeferredItem<BlockItem> MAILBOX_ITEM = ITEMS.registerSimpleBlockItem(MAILBOX);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MailboxBlock.Box>> MAILBOX_BE =
            BLOCK_ENTITIES.register("mailbox", () -> BlockEntityType.Builder.of(MailboxBlock.Box::new,MAILBOX.get()).build(null));

    public static final DeferredBlock<MilkVatBlock> MILK_VAT = BLOCKS.register("milk_vat",
            () -> new MilkVatBlock(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                    .strength(4f,1200f).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK)));
    public static final DeferredBlock<Block> MILK_VAT_SECTION = BLOCKS.register("milk_vat_section",
            () -> new Block(BlockBehaviour.Properties.of().mapColor(MapColor.METAL)
                    .strength(3f,6f).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> MILK_VAT_ITEM = ITEMS.registerSimpleBlockItem(MILK_VAT);
    public static final DeferredItem<BlockItem> MILK_VAT_SECTION_ITEM = ITEMS.registerSimpleBlockItem(MILK_VAT_SECTION);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MilkVat>> MILK_VAT_BE =
            BLOCK_ENTITIES.register("milk_vat", () -> BlockEntityType.Builder.of(MilkVat::new,MILK_VAT.get()).build(null));

    public static final DeferredBlock<IrrigationPipeBlock> IRRIGATION_PIPE = BLOCKS.register("irrigation_pipe",
            () -> new IrrigationPipeBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                    .strength(2.0f).sound(SoundType.WOOD).noOcclusion()));
    public static final DeferredItem<BlockItem> PIPE_ITEM = ITEMS.registerSimpleBlockItem(IRRIGATION_PIPE);
    public static final DeferredBlock<IrrigationValveBlock> IRRIGATION_VALVE = BLOCKS.register("irrigation_valve",
            () -> new IrrigationValveBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
                    .strength(2.0f).sound(SoundType.WOOD).noOcclusion()));
    public static final DeferredItem<BlockItem> VALVE_ITEM = ITEMS.registerSimpleBlockItem(IRRIGATION_VALVE);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<IrrigationValve>> IRRIGATION_VALVE_BE =
            BLOCK_ENTITIES.register("irrigation_valve", () -> BlockEntityType.Builder
                    .of(IrrigationValve::new, IRRIGATION_VALVE.get()).build(null));
    public static final DeferredItem<BlockItem> FRAME_ITEM = ITEMS.registerSimpleBlockItem(FACTORIA_FRAME);
    public static final DeferredItem<BlockItem> ROOF_ITEM = ITEMS.registerSimpleBlockItem(FACTORIA_ROOF);
    public static final DeferredItem<BlockItem> CORE_ITEM = ITEMS.registerSimpleBlockItem(FACTORIA_CORE);
    public static final DeferredItem<BlockItem> STALL_ITEM = ITEMS.registerSimpleBlockItem(MARKET_STALL);
    public static final DeferredItem<MarketPlannerItem> MARKET_PLANNER = ITEMS.register("market_planner",
            () -> new MarketPlannerItem(new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FactoriaCoreBlockEntity>> FACTORIA_CORE_BE =
            BLOCK_ENTITIES.register("factoria_core", () -> BlockEntityType.Builder
                    .of(FactoriaCoreBlockEntity::new, FACTORIA_CORE.get())
                    .build(null));
    public static final DeferredHolder<MenuType<?>, MenuType<FactoriaCoreMenu>> FACTORIA_CORE_MENU =
            MENUS.register("factoria_core", () -> IMenuTypeExtension.create(FactoriaCoreMenu::fromNetwork));

    public Frontier(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        PayrollReceipts.ATTACHMENTS.register(modBus);
        modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey().equals(CreativeModeTabs.FUNCTIONAL_BLOCKS)) {
                event.accept(CORE_ITEM);
                event.accept(FRAME_ITEM);
                event.accept(ROOF_ITEM);
                event.accept(STALL_ITEM);
                event.accept(VALVE_ITEM);
                event.accept(PIPE_ITEM);
                event.accept(MAILBOX_ITEM);
                event.accept(MILK_VAT_ITEM);
                event.accept(MILK_VAT_SECTION_ITEM);
            } else if (event.getTabKey().equals(CreativeModeTabs.TOOLS_AND_UTILITIES)) {
                event.accept(MARKET_PLANNER);
            }
        });
    }
}
