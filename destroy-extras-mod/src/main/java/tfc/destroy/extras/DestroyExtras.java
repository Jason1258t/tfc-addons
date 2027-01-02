package tfc.destroy.extras;

import com.george_vi.electroenergetics.CEECreativeTab;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import org.apache.commons.lang3.mutable.MutableObject;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import blusunrize.immersiveengineering.api.multiblocks.MultiblockHandler;
import blusunrize.immersiveengineering.api.multiblocks.blocks.MultiblockRegistration;
import tfc.destroy.extras.electrolyzer.ElectrolyzerLogic;
import tfc.destroy.extras.electrolyzer.ElectrolyzerMenu;
import tfc.destroy.extras.electrolyzer.ElectrolyzerMultiblock;
import tfc.destroy.extras.electrolyzer.ElectrolyzerStructure;
import tfc.destroy.extras.electrolyzer.ExtrasMultiblockBuilder;
import tfc.destroy.extras.electrolyzer.MembraneElectrolyzerBlock;
import tfc.destroy.extras.etching.EtchingBathBlock;
import tfc.destroy.extras.gas.GasTankMultiblock;
import tfc.destroy.extras.gas.GasPipes;
import tfc.destroy.extras.gas.GasFillingStation;
import tfc.destroy.extras.dust.MetalDusts;
import tfc.destroy.extras.etching.EtchingBathBlockEntity;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlock;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.heat.VatElectricHeat;
import tfc.destroy.extras.uv.VatUvLampBlock;
import tfc.destroy.extras.fluids.FluidInterfaceBlock;
import tfc.destroy.extras.fluids.FluidInterfaceBlockEntity;
import tfc.destroy.extras.fluids.IdentifiedFluids;

import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.core.registries.BuiltInRegistries;
import tfc.destroy.extras.etching.EtchingBathArmType;

/** Недостающие машины и процессы Destroy; химия и платы здесь не дублируются. */
@Mod(DestroyExtras.MOD_ID)
public final class DestroyExtras {
    public static final String MOD_ID = "destroy_extras";

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD_ID);

    public static final DeferredBlock<MembraneElectrolyzerBlock> ELECTROLYZER_BLOCK = BLOCKS.register(
        "membrane_electrolyzer", () -> new MembraneElectrolyzerBlock(BlockBehaviour.Properties.of()
            .strength(3.0f).requiresCorrectToolForDrops()));
    public static final DeferredItem<BlockItem> ELECTROLYZER_ITEM = ITEMS.register("membrane_electrolyzer",
        () -> new BlockItem(ELECTROLYZER_BLOCK.get(), new Item.Properties()) {
            @Override
            public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                super.appendHoverText(stack, context, tooltip, flag);
                tooltip.add(Component.translatable("tooltip.destroy_extras.electrolyzer.power"));
                tooltip.add(Component.translatable("tooltip.destroy_extras.electrolyzer.outputs"));
                tooltip.add(Component.translatable("tooltip.destroy_extras.electrolyzer.structure"));
                tooltip.add(Component.translatable("tooltip.destroy_extras.electrolyzer.membrane"));
            }
        });
    public static final DeferredItem<Item> MEMBRANE_ITEM = ITEMS.register("membrane",
        () -> new Item(new Item.Properties().durability(ElectrolyzerLogic.MEMBRANE_OPERATIONS)));
    /** Собранный электролизёр: блок, блок-сущности и регистрация мультиблока IE (порядок полей важен — регистры выше). */
    public static final MultiblockRegistration<ElectrolyzerLogic.State> ELECTROLYZER = ElectrolyzerLogic.REGISTRATION;
    public static ElectrolyzerMultiblock ELECTROLYZER_MULTIBLOCK;
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, MOD_ID);
    public static final DeferredHolder<MenuType<?>, MenuType<ElectrolyzerMenu>> ELECTROLYZER_MENU = MENUS.register("electrolyzer", () -> {
        MutableObject<MenuType<ElectrolyzerMenu>> type = new MutableObject<>();
        type.setValue(new MenuType<>((id, inventory) -> ElectrolyzerMenu.makeClient(type.getValue(), id, inventory), FeatureFlags.VANILLA_SET));
        return type.getValue();
    });
    public static final DeferredBlock<VatUvLampBlock> UV_LAMP = BLOCKS.register("vat_uv_lamp",
        () -> new VatUvLampBlock(BlockBehaviour.Properties.of().strength(1.5F).noOcclusion()
            .sound(net.minecraft.world.level.block.SoundType.COPPER)
            .lightLevel(state -> state.getValue(VatUvLampBlock.LIT) ? 5 : 0)));
    public static final DeferredItem<BlockItem> UV_LAMP_ITEM = ITEMS.register("vat_uv_lamp",
        () -> new BlockItem(UV_LAMP.get(), new Item.Properties()) {
            @Override
            public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
                super.appendHoverText(stack, context, tooltip, flag);
                tooltip.add(Component.translatable("tooltip.destroy_extras.vat_uv_lamp.mount"));
                tooltip.add(Component.translatable("tooltip.destroy_extras.vat_uv_lamp.control"));
            }
        });
    public static final DeferredBlock<EtchingBathBlock> ETCHING_BATH_BLOCK = BLOCKS.register("etching_bath",
        () -> new EtchingBathBlock(BlockBehaviour.Properties.of().strength(3.0f).requiresCorrectToolForDrops().noOcclusion()));
    public static final DeferredItem<BlockItem> ETCHING_BATH_ITEM = ITEMS.register("etching_bath",
        () -> new BlockItem(ETCHING_BATH_BLOCK.get(), new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EtchingBathBlockEntity>> ETCHING_BATH_BE =
        BLOCK_ENTITIES.register("etching_bath", () -> BlockEntityType.Builder
            .of(EtchingBathBlockEntity::new, ETCHING_BATH_BLOCK.get()).build(null));
    public static final DeferredBlock<MetallurgicalProcessorBlock> METALLURGY_BLOCK = BLOCKS.register("metallurgical_processor",
        () -> new MetallurgicalProcessorBlock(BlockBehaviour.Properties.of().strength(3.0f).requiresCorrectToolForDrops().noOcclusion()));
    public static final DeferredItem<BlockItem> METALLURGY_ITEM = ITEMS.register("metallurgical_processor",
        () -> new BlockItem(METALLURGY_BLOCK.get(), new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MetallurgicalProcessorBlockEntity>> METALLURGY_BE =
        BLOCK_ENTITIES.register("metallurgical_processor", () -> BlockEntityType.Builder
            .of(MetallurgicalProcessorBlockEntity::new, METALLURGY_BLOCK.get()).build(null));

    public static final DeferredBlock<FluidInterfaceBlock> FLUID_INTERFACE_BLOCK = BLOCKS.register("fluid_interface",
        () -> new FluidInterfaceBlock(BlockBehaviour.Properties.of().strength(3).requiresCorrectToolForDrops().noOcclusion()));
    public static final DeferredItem<BlockItem> FLUID_INTERFACE_ITEM = ITEMS.register("fluid_interface",
        () -> new BlockItem(FLUID_INTERFACE_BLOCK.get(), new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FluidInterfaceBlockEntity>> FLUID_INTERFACE_BE =
        BLOCK_ENTITIES.register("fluid_interface", () -> BlockEntityType.Builder
            .of(FluidInterfaceBlockEntity::new, FLUID_INTERFACE_BLOCK.get()).build(null));

    public static final DeferredItem<Item> ROASTED_TETRAHEDRITE = intermediate("roasted_tetrahedrite");
    public static final DeferredItem<Item> ROASTED_SPHALERITE = intermediate("roasted_sphalerite");
    public static final DeferredItem<Item> GANGUE = intermediate("gangue");
    public static final DeferredItem<Item> IRON_RESIDUE = intermediate("iron_residue");
    public static final DeferredItem<Item> RED_MUD = intermediate("red_mud");
    public static final DeferredItem<Item> ALUMINUM_HYDROXIDE = intermediate("aluminum_hydroxide");
    public static final DeferredItem<Item> ALUMINA = intermediate("alumina");
    public static final DeferredItem<Item> CEMENT_COPPER = intermediate("cement_copper");
    public static final DeferredItem<Item> NICKEL_SULFIDE = intermediate("nickel_sulfide");
    public static final DeferredItem<Item> ELECTRONIC_SCRAP = intermediate("electronic_scrap");
    public static final DeferredItem<Item> PRECIOUS_RESIDUE = intermediate("precious_residue");
    public static final DeferredItem<Item> STABILIZED_TAILINGS = intermediate("stabilized_tailings");

    private static DeferredItem<Item> intermediate(String id) {
        return ITEMS.register(id, () -> new Item(new Item.Properties()));
    }

    private static final DeferredRegister<CreativeModeTab> TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MOD_ID);
    static {
        TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.destroy_extras"))
            .icon(() -> new ItemStack(ETCHING_BATH_ITEM.get()))
            .displayItems((parameters, output) -> BuiltInRegistries.ITEM.entrySet().stream()
                .filter(entry -> entry.getKey().location().getNamespace().equals(MOD_ID))
                .forEach(entry -> output.accept(entry.getValue())))
            .build());
    }

    public DestroyExtras(IEventBus modBus) {
        TABS.register(modBus);
        IdentifiedFluids.register(modBus);
        EtchingBathArmType.register(modBus);
        GasTankMultiblock.register();
        GasPipes.register(modBus);
        GasFillingStation.register(modBus);
        tfc.destroy.extras.air.AirCollector.register(modBus);
        tfc.destroy.extras.reactor.Reactors.register();
        tfc.destroy.extras.column.Column.register(modBus);
        tfc.destroy.extras.centrifuge.Centrifuge.register(modBus);
        tfc.destroy.extras.cold.Refrigerator.register(modBus);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        ExtrasRecipeTypes.register(modBus);
        MetalDusts.register(modBus);
        ELECTROLYZER_MULTIBLOCK = new ElectrolyzerMultiblock();
        MultiblockHandler.registerMultiblock(ELECTROLYZER_MULTIBLOCK);
        ExtrasMultiblockBuilder.registerOnModBus(modBus);
        modBus.addListener(DestroyExtras::capabilities);
        modBus.addListener(VatElectricHeat::register);
        modBus.addListener(DestroyExtras::creativeTab);
    }

    public static ResourceLocation rl(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, FLUID_INTERFACE_BE.get(), (be, side) -> be.port(side));
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ETCHING_BATH_BE.get(),
            (be, side) -> side == net.minecraft.core.Direction.DOWN ? be.wasteOutlet : be.fluids);
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ETCHING_BATH_BE.get(), (be, side) -> be.automation);
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, METALLURGY_BE.get(), (be, side) -> {
            if (side == Direction.NORTH) return be.reagent;
            if (side == Direction.EAST) return be.output;
            if (side == Direction.SOUTH) return be.secondaryOutput;
            return be.input;
        });
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, METALLURGY_BE.get(), (be, side) -> be.itemPort(side));
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CEECreativeTab.CREATIVE_TAB)) {
            event.accept(ELECTROLYZER_ITEM.get());
            event.accept(MEMBRANE_ITEM.get());
            event.accept(GasPipes.PIPE_ITEM.get());
            event.accept(GasPipes.VALVE_ITEM.get());
            GasFillingStation.addToTab(event);
            tfc.destroy.extras.air.AirCollector.addToTab(event);
            event.accept(tfc.destroy.extras.centrifuge.Centrifuge.ITEM.get());
            tfc.destroy.extras.cold.Refrigerator.addToTab(event);
            event.accept(ETCHING_BATH_ITEM.get());
            event.accept(FLUID_INTERFACE_ITEM.get());
            event.accept(METALLURGY_ITEM.get());
            event.accept(ROASTED_TETRAHEDRITE.get());
            event.accept(ROASTED_SPHALERITE.get());
            event.accept(GANGUE.get());
            event.accept(IRON_RESIDUE.get());
            event.accept(RED_MUD.get());
            event.accept(ALUMINUM_HYDROXIDE.get());
            event.accept(ALUMINA.get());
            event.accept(CEMENT_COPPER.get());
            event.accept(NICKEL_SULFIDE.get());
            event.accept(ELECTRONIC_SCRAP.get());
            event.accept(PRECIOUS_RESIDUE.get());
            event.accept(STABILIZED_TAILINGS.get());
        }
    }
}
