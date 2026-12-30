package ee.extras;

import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEECreativeTab;
import com.george_vi.electroenergetics.CEEItems;
import com.george_vi.electroenergetics.config.CEEConfigs;
import com.george_vi.electroenergetics.CEERegistries;
import com.george_vi.electroenergetics.content.bundled_wire.BundledWireTerminationDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDevice;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.simulation.WireType;
import ee.extras.machine.ElectricDeployerBlock;
import ee.extras.machine.WallDisconnectBlock;
import ee.extras.machine.ElectricDeployerBlockEntity;
import ee.extras.machine.ElectricDeployerRenderer;
import ee.extras.machine.ElectricMixerBlock;
import ee.extras.machine.ElectricMixerBlockEntity;
import ee.extras.machine.ElectricMixerRenderer;
import ee.extras.machine.FluidDispenserBlock;
import ee.extras.machine.MeteringPumpBlock;
import ee.extras.machine.MeteringPumpRenderer;
import ee.extras.machine.MeteringPumpBlockEntity;
import ee.extras.machine.FluidDispenserBlockEntity;
import ee.extras.machine.FluidDispenserRenderer;
import ee.extras.machine.MotorMachineDevice;
import ee.extras.machine.ElectricPressBlock;
import ee.extras.machine.ElectricPressBlockEntity;
import ee.extras.machine.ElectricPressRenderer;
import ee.extras.machine.PressMotorDevice;
import ee.extras.motor.BeltMotorDevice;
import ee.extras.motor.BeltMotorItem;
import ee.extras.ac.AcBlocks;
import ee.extras.cable.CableCapItem;
import ee.extras.cable.CableEvents;
import ee.extras.cable.CableHud;
import ee.extras.cable.CableInsulatorBlock;
import ee.extras.cable.CableKind;
import ee.extras.cable.CableWires;
import ee.extras.cable.FourCoreSpoolItem;
import ee.extras.cable.FourCoreTerminationBlock;
import ee.extras.cable.PhaseTapBlock;
import ee.extras.computer.ComputerPowerBlock;
import ee.extras.computer.ComputerPowerDevice;
import ee.extras.computer.PocketCharge;
import ee.extras.lantern.EeFloodlight;
import ee.extras.lantern.LanternBlock;
import ee.extras.lantern.LanternConversion;
import ee.extras.lantern.LanternDevice;
import ee.extras.lines.LineWire;
import ee.extras.lines.LinesClient;
import ee.extras.lines.Tension;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbProgramPackets;
import ee.extras.solar.SolarPanelBlock;
import ee.extras.solar.SolarPanelBlockEntity;
import ee.extras.converter.BidiConverterBlock;
import ee.extras.converter.BidiConverterBlockEntity;
import ee.extras.converter.BidiConverterDevice;
import ee.extras.converter.CableConverterBlock;
import ee.extras.converter.CableConverterDevice;
import ee.extras.generator.GeneratorClient;
import ee.extras.generator.GeneratorDevice;
import ee.extras.generator.KineticGeneratorBlock;
import ee.extras.generator.KineticGeneratorBlockEntity;
import com.simibubi.create.api.stress.BlockStressValues;
import com.mojang.logging.LogUtils;
import java.util.function.Supplier;
import org.slf4j.Logger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import com.simibubi.create.foundation.utility.DistExecutor;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Дополнения к Create Electro Energetics для сборки TFC Studio (до 2.0 — «EE Rectifiers», modId ee_rectifier):
 * выпрямители и сетевые инверторы двух ступеней мощности, компактный кинетический генератор, двусторонний преобразователь EE ↔ FE, двух- и четырёхжильные кабели (катушка двухпроводного кабеля EE
 * в 1.1.2 не доделана — прокладку делает этот мод), кабельные изоляторы, фонарь IE на двухпроводном кабеле.
 */
@Mod(EeExtras.MOD_ID)
public class EeExtras {
    public static final String MOD_ID = "ee_extras";
    public static final Logger LOGGER = LogUtils.getLogger();
    /** Прежний modId: блоки, предметы и устройства EE из мира 1.x переходят на новые id по псевдонимам */
    static final String OLD_ID = "ee_rectifier";

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    public static final DeferredItem<BeltMotorItem> BELT_MOTOR_ITEM =
            ITEMS.registerItem("belt_motor", BeltMotorItem::new);
    public static final DeferredRegister<SimulatedDeviceType<?>> DEVICES =
            DeferredRegister.create(CEERegistries.SIMULATED_DEVICE_TYPE, MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MOD_ID);
    public static final DeferredRegister<WireType> WIRES = DeferredRegister.create(CEERegistries.WIRE_TYPE, MOD_ID);

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<PressMotorDevice>> ELECTRIC_PRESS_DEVICE =
            DEVICES.register("electric_press", () -> new SimulatedDeviceType<>(rl("electric_press"), PressMotorDevice::new));
    public static final DeferredBlock<ElectricPressBlock> ELECTRIC_PRESS =
            BLOCKS.register("electric_press", () -> new ElectricPressBlock(metal().noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> ELECTRIC_PRESS_ITEM =
            ITEMS.registerSimpleBlockItem(ELECTRIC_PRESS);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ElectricPressBlockEntity>> ELECTRIC_PRESS_BE =
            BLOCK_ENTITIES.register("electric_press", () -> BlockEntityType.Builder
                    .of(ElectricPressBlockEntity::new, ELECTRIC_PRESS.get()).build(null));

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<MotorMachineDevice>> ELECTRIC_MIXER_DEVICE =
            DEVICES.register("electric_mixer", () -> new SimulatedDeviceType<>(rl("electric_mixer"),
                    (type, level, pos, data) -> new MotorMachineDevice(type, level, pos, data, 160)));
    public static final DeferredBlock<ElectricMixerBlock> ELECTRIC_MIXER =
            BLOCKS.register("electric_mixer", () -> new ElectricMixerBlock(metal().noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> ELECTRIC_MIXER_ITEM = ITEMS.registerSimpleBlockItem(ELECTRIC_MIXER);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ElectricMixerBlockEntity>> ELECTRIC_MIXER_BE =
            BLOCK_ENTITIES.register("electric_mixer", () -> BlockEntityType.Builder
                    .of(ElectricMixerBlockEntity::new, ELECTRIC_MIXER.get()).build(null));

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<MotorMachineDevice>> ELECTRIC_DEPLOYER_DEVICE =
            DEVICES.register("electric_deployer", () -> new SimulatedDeviceType<>(rl("electric_deployer"),
                    (type, level, pos, data) -> new MotorMachineDevice(type, level, pos, data, 160)));
    public static final DeferredBlock<ElectricDeployerBlock> ELECTRIC_DEPLOYER =
            BLOCKS.register("electric_deployer", () -> new ElectricDeployerBlock(metal().noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> ELECTRIC_DEPLOYER_ITEM = ITEMS.registerSimpleBlockItem(ELECTRIC_DEPLOYER);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ElectricDeployerBlockEntity>> ELECTRIC_DEPLOYER_BE =
            BLOCK_ENTITIES.register("electric_deployer", () -> BlockEntityType.Builder
                    .of(ElectricDeployerBlockEntity::new, ELECTRIC_DEPLOYER.get()).build(null));

    public static final DeferredBlock<FluidDispenserBlock> FLUID_DISPENSER =
            BLOCKS.register("fluid_dispenser", () -> new FluidDispenserBlock(metal().noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> FLUID_DISPENSER_ITEM = ITEMS.registerSimpleBlockItem(FLUID_DISPENSER);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FluidDispenserBlockEntity>> FLUID_DISPENSER_BE =
            BLOCK_ENTITIES.register("fluid_dispenser", () -> BlockEntityType.Builder
                    .of(FluidDispenserBlockEntity::new, FLUID_DISPENSER.get()).build(null));

    public static final DeferredBlock<MeteringPumpBlock> METERING_PUMP =
            BLOCKS.register("metering_pump", () -> new MeteringPumpBlock(metal().noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> METERING_PUMP_ITEM = ITEMS.registerSimpleBlockItem(METERING_PUMP);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeteringPumpBlockEntity>> METERING_PUMP_BE =
            BLOCK_ENTITIES.register("metering_pump", () -> BlockEntityType.Builder
                    .of(MeteringPumpBlockEntity::new, METERING_PUMP.get()).build(null));

    public static final DeferredBlock<WallDisconnectBlock> WALL_DISCONNECT =
            BLOCKS.register("wall_disconnect", () -> new WallDisconnectBlock(metal().noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredItem<BlockItem> WALL_DISCONNECT_ITEM = ITEMS.registerSimpleBlockItem(WALL_DISCONNECT);

    public static final Kind<RectifierDevice> THREE_PHASE = new Kind<>(Layout.THREE_PHASE, Tier.LIGHT, RectifierDevice::new);
    public static final Kind<RectifierDevice> SINGLE_PHASE = new Kind<>(Layout.SINGLE_PHASE, Tier.LIGHT, RectifierDevice::new);
    public static final Kind<RectifierDevice> HEAVY_THREE_PHASE = new Kind<>(Layout.THREE_PHASE, Tier.HEAVY, RectifierDevice::new);
    public static final Kind<RectifierDevice> HEAVY_SINGLE_PHASE = new Kind<>(Layout.SINGLE_PHASE, Tier.HEAVY, RectifierDevice::new);
    public static final Kind<InverterDevice> THREE_PHASE_INVERTER =
            new Kind<>(Layout.THREE_PHASE_INVERTER, Tier.LIGHT, InverterDevice::new);
    public static final Kind<InverterDevice> SINGLE_PHASE_INVERTER =
            new Kind<>(Layout.SINGLE_PHASE_INVERTER, Tier.LIGHT, InverterDevice::new);
    public static final Kind<InverterDevice> HEAVY_THREE_PHASE_INVERTER =
            new Kind<>(Layout.THREE_PHASE_INVERTER, Tier.HEAVY, InverterDevice::new);
    public static final Kind<InverterDevice> HEAVY_SINGLE_PHASE_INVERTER =
            new Kind<>(Layout.SINGLE_PHASE_INVERTER, Tier.HEAVY, InverterDevice::new);
    /** Порядок во вкладке творческого режима */
    static final Kind<?>[] POWER = {SINGLE_PHASE, THREE_PHASE, HEAVY_SINGLE_PHASE, HEAVY_THREE_PHASE,
            SINGLE_PHASE_INVERTER, THREE_PHASE_INVERTER, HEAVY_SINGLE_PHASE_INVERTER, HEAVY_THREE_PHASE_INVERTER};

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<BidiConverterDevice>> CONVERTER_DEVICE =
            DEVICES.register("bidirectional_converter", () -> new SimulatedDeviceType<BidiConverterDevice>(
                    rl("bidirectional_converter"),
                    (type, level, pos, devices) -> new BidiConverterDevice(level, pos, devices, type)));
    public static final DeferredBlock<BidiConverterBlock> CONVERTER = BLOCKS.register("bidirectional_converter",
            () -> new BidiConverterBlock(metal()));
    public static final DeferredItem<Item> CONVERTER_ITEM = ITEMS.register("bidirectional_converter",
            () -> new TooltipBlockItem(CONVERTER.get(), new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<BidiConverterBlockEntity>> CONVERTER_BE =
            BLOCK_ENTITIES.register("bidirectional_converter", () -> BlockEntityType.Builder
                    .of(BidiConverterBlockEntity::new, CONVERTER.get()).build(null));

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<GeneratorDevice>> KINETIC_GENERATOR_DEVICE =
            DEVICES.register("compact_kinetic_generator", () -> new SimulatedDeviceType<GeneratorDevice>(
                    rl("compact_kinetic_generator"), (type, level, pos, devices) ->
                            new GeneratorDevice(level, pos, devices, type, KineticGeneratorBlockEntity.NOMINAL)));
    public static final DeferredBlock<KineticGeneratorBlock> KINETIC_GENERATOR = BLOCKS.register("compact_kinetic_generator",
            () -> new KineticGeneratorBlock(metal()));
    public static final DeferredItem<Item> KINETIC_GENERATOR_ITEM = ITEMS.register("compact_kinetic_generator",
            () -> new TooltipBlockItem(KINETIC_GENERATOR.get(), new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<KineticGeneratorBlockEntity>> KINETIC_GENERATOR_BE =
            BLOCK_ENTITIES.register("compact_kinetic_generator", () -> BlockEntityType.Builder
                    .of(KineticGeneratorBlockEntity::new, KINETIC_GENERATOR.get()).build(null));

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<GeneratorDevice>> SOLAR_PANEL_DEVICE =
            DEVICES.register("solar_panel", () -> new SimulatedDeviceType<GeneratorDevice>(rl("solar_panel"),
                    (type, level, pos, devices) -> new GeneratorDevice(level, pos, devices, type, SolarPanelBlockEntity.MAX_POWER)));
    public static final DeferredBlock<SolarPanelBlock> SOLAR_PANEL = BLOCKS.register("solar_panel",
            () -> new SolarPanelBlock(metal()));
    public static final DeferredItem<Item> SOLAR_PANEL_ITEM = ITEMS.register("solar_panel",
            () -> new TooltipBlockItem(SOLAR_PANEL.get(), new Item.Properties()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SolarPanelBlockEntity>> SOLAR_PANEL_BE =
            BLOCK_ENTITIES.register("solar_panel", () -> BlockEntityType.Builder
                    .of(SolarPanelBlockEntity::new, SOLAR_PANEL.get()).build(null));

    public static final DeferredBlock<FourCoreTerminationBlock> FOUR_CORE_TERMINATION = BLOCKS.register(
            "four_core_termination", () -> new FourCoreTerminationBlock(metal()));
    public static final DeferredItem<Item> FOUR_CORE_TERMINATION_ITEM = ITEMS.register("four_core_termination",
            () -> new TooltipBlockItem(FOUR_CORE_TERMINATION.get(), new Item.Properties()));
    public static final DeferredBlock<PhaseTapBlock> PHASE_TAP = BLOCKS.register(
            "four_core_tap", () -> new PhaseTapBlock(metal()));
    public static final DeferredItem<Item> PHASE_TAP_ITEM = ITEMS.register("four_core_tap",
            () -> new TooltipBlockItem(PHASE_TAP.get(), new Item.Properties()));
    public static final DeferredBlock<CableInsulatorBlock> DUPLEX_INSULATOR = BLOCKS.register(
            "duplex_cable_insulator", () -> new CableInsulatorBlock(ceramic(), CableKind.DUPLEX));
    public static final DeferredItem<Item> DUPLEX_INSULATOR_ITEM = ITEMS.register("duplex_cable_insulator",
            () -> new TooltipBlockItem(DUPLEX_INSULATOR.get(), new Item.Properties()));
    public static final DeferredBlock<CableInsulatorBlock> FOUR_CORE_INSULATOR = BLOCKS.register(
            "four_core_cable_insulator", () -> new CableInsulatorBlock(ceramic(), CableKind.FOUR_CORE));
    public static final DeferredItem<Item> FOUR_CORE_INSULATOR_ITEM = ITEMS.register("four_core_cable_insulator",
            () -> new TooltipBlockItem(FOUR_CORE_INSULATOR.get(), new Item.Properties()));
    /** Фонарь IE в сети EE (lantern/): предмета нет — делается из фонаря IE катушкой кабеля, ломается в него же */
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<LanternDevice>> LANTERN_DEVICE =
            DEVICES.register("electric_lantern", () -> new SimulatedDeviceType<LanternDevice>(rl("electric_lantern"),
                    (type, level, pos, devices) -> new LanternDevice(level, pos, devices, type)));
    public static final DeferredBlock<LanternBlock> LANTERN = BLOCKS.register("electric_lantern",
            () -> new LanternBlock(metal().strength(3.0f, 15.0f).sound(SoundType.METAL).lightLevel(LanternBlock::light)));

    /** Кабельный преобразователь (converter/): двухжильный кабель EE → FE в блок за задней гранью */
    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<CableConverterDevice>> CABLE_CONVERTER_DEVICE =
            DEVICES.register("cable_converter", () -> new SimulatedDeviceType<CableConverterDevice>(rl("cable_converter"),
                    (type, level, pos, devices) -> new CableConverterDevice(level, pos, devices, type)));
    public static final DeferredBlock<CableConverterBlock> CABLE_CONVERTER = BLOCKS.register("cable_converter",
            () -> new CableConverterBlock(metal()));
    public static final DeferredItem<Item> CABLE_CONVERTER_ITEM = ITEMS.register("cable_converter",
            () -> new TooltipBlockItem(CABLE_CONVERTER.get(), new Item.Properties()));

    public static final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<BundledWireTerminationDevice>> COMPUTER_POWER_DEVICE =
            DEVICES.register("computer_power", () -> new SimulatedDeviceType<>(rl("computer_power"), (type, level, pos, devices) -> new ComputerPowerDevice(level, pos, devices, type)));
    public static final DeferredBlock<ComputerPowerBlock> COMPUTER_INLET = BLOCKS.register("computer_power_inlet",
            () -> new ComputerPowerBlock(metal(), false));
    public static final DeferredBlock<ComputerPowerBlock> POCKET_CHARGER = BLOCKS.register("pocket_charger",
            () -> new ComputerPowerBlock(metal(), true));
    public static final DeferredItem<Item> COMPUTER_INLET_ITEM = ITEMS.register("computer_power_inlet",
            () -> new TooltipBlockItem(COMPUTER_INLET.get(), new Item.Properties()));
    public static final DeferredItem<Item> POCKET_CHARGER_ITEM = ITEMS.register("pocket_charger",
            () -> new TooltipBlockItem(POCKET_CHARGER.get(), new Item.Properties()));

    public static final DeferredItem<ee.extras.cable.ThinSpoolItem> THIN_SPOOL = ITEMS.register("thin_insulated_wire_spool",
            () -> new ee.extras.cable.ThinSpoolItem(new Item.Properties().stacksTo(16)));
    public static final DeferredItem<com.george_vi.electroenergetics.content.wire_spool.WireSpoolItem> THIN_SINGLE_SPOOL =
            ITEMS.register("thin_single_wire_spool", () -> new com.george_vi.electroenergetics.content.wire_spool.WireSpoolItem(
                    new Item.Properties().stacksTo(16), ee.extras.cable.CableWires.THIN_SINGLE));
    public static final DeferredItem<com.george_vi.electroenergetics.content.wire_spool.WireSpoolItem> DECORATIVE_SINGLE_SPOOL =
            ITEMS.register("decorative_single_wire_spool", () -> new com.george_vi.electroenergetics.content.wire_spool.WireSpoolItem(
                    new Item.Properties().stacksTo(16), ee.extras.cable.CableWires.DECORATIVE_SINGLE));
    public static final DeferredItem<FourCoreSpoolItem> FOUR_CORE_SPOOL = ITEMS.register("four_core_cable_spool",
            () -> new FourCoreSpoolItem(new Item.Properties().stacksTo(16)));
    /** Крышка двухжильного кабеля (cable/CableCap): модификатор прибора EE с двумя контактами, своего блока нет */
    public static final DeferredItem<CableCapItem> CABLE_CAP = ITEMS.register("duplex_cable_cap",
            () -> new CableCapItem(new Item.Properties()));

    /** Устройство EE выпрямителя или инвертора */
    interface Factory<D extends SimulatedDevice> {
        D create(Level level, BlockPos pos, DevicesSavedData devices, SimulatedDeviceType<?> type, Layout layout, Tier tier);
    }

    /** Блок, предмет и тип устройства EE одного выпрямителя или инвертора; id — приставка ступени + id раскладки */
    public static final class Kind<D extends SimulatedDevice> {
        public final Tier tier;
        public final DeferredHolder<SimulatedDeviceType<?>, SimulatedDeviceType<D>> device;
        public final DeferredBlock<PowerBlock<D>> block;
        public final DeferredItem<Item> item;

        Kind(Layout layout, Tier tier, Factory<D> factory) {
            this.tier = tier;
            String id = tier.prefix + layout.id();
            device = DEVICES.register(id, () -> new SimulatedDeviceType<D>(rl(id),
                    (type, level, pos, devices) -> factory.create(level, pos, devices, type, layout, tier)));
            block = BLOCKS.register(id, () -> new PowerBlock<>(metal(), layout, tier, device::get));
            item = ITEMS.register(id, () -> new TooltipBlockItem(block.get(), new Item.Properties()));
            // Выпрямители 1.x (ee_rectifier) — только лёгкие
            if (tier == Tier.LIGHT && layout.id().endsWith("_rectifier")) alias(id);
        }
    }

    public static ResourceLocation rl(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    public static BlockBehaviour.Properties metal() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0f, 6.0f)
                .sound(SoundType.NETHERITE_BLOCK)
                .noOcclusion();
    }

    static BlockBehaviour.Properties ceramic() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.TERRACOTTA_WHITE)
                .strength(1.0f, 3.0f)
                .sound(SoundType.STONE)
                .noOcclusion();
    }

    /** ee_rectifier:x → ee_extras:x для блока, предмета и устройства EE (выпрямители из версии 1.x) */
    static void alias(String id) {
        ResourceLocation from = ResourceLocation.fromNamespaceAndPath(OLD_ID, id);
        BLOCKS.addAlias(from, rl(id));
        ITEMS.addAlias(from, rl(id));
        DEVICES.addAlias(from, rl(id));
    }

    public EeExtras(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        AcBlocks.init();
        CableWires.init();
        ee.extras.redstone.Signals.register();
        LineWire.register();
        PcbItems.init();
        // Thermometer (только если TFC установлен и класс доступен)
        if (ModList.get().isLoaded("tfc")) {
            try {
                Class.forName("ee.extras.thermometer.Thermometer").getMethod("init").invoke(null);
            } catch (ReflectiveOperationException ignored) {
                // Класс Thermometer не скомпилирован (нет официального TFC в libs) — пропускаем
            }
        }
        // Прожектор — наследник блока IE, поэтому его класс и регистрация только при IE (фонарю IE не нужен)
        if (ModList.get().isLoaded("immersiveengineering")) EeFloodlight.init(modBus);
        Tension.register(modBus);
        PcbItems.register(modBus);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ee.extras.pcb.PcbEditorPackets.register(modBus);
            ee.extras.pcb.PcbProgramPackets.register(modBus);
        }
        ee.extras.wire.SurfaceWires.register(modBus, container);
        ee.extras.wire.WireComponents.register(modBus);
        ee.extras.panel.PanelModules.register(modBus);
        ee.extras.machine.MachineDrive.registerControls();
        // Регистрация порта CC: Tweaked — только если ComputerCraft доступен (класс загружается через рефлексию,
        // чтобы сборка не падала без jar CC в libs).
        if (ModList.get().isLoaded("computercraft")) {
            try {
                Class.forName("ee.extras.computer.PcbCcPortRegistration")
                        .getMethod("init", IEventBus.class).invoke(null, modBus);
            } catch (Exception e) {
                throw new IllegalStateException("CC port registration failed", e);
            }
        }
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        DEVICES.register("belt_motor", () -> BeltMotorDevice.TYPE);
        DEVICES.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        WIRES.register(modBus);
        modBus.addListener(EeExtras::addToTab);
        modBus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(Tension::tuneIronSag));
        // Нагрузка на вал — через реестр Create: её же показывают подсказка предмета и очки инженера
        modBus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(() -> BlockStressValues.IMPACTS.register(
                KINETIC_GENERATOR.get(), () -> KineticGeneratorBlockEntity.STRESS_PER_RPM)));
        modBus.addListener(EeExtras::capabilities);
        if (ModList.get().isLoaded("computercraft")) {
            try {
                Class<?> reg = Class.forName("ee.extras.computer.PcbCcPortRegistration");
                modBus.addListener((RegisterCapabilitiesEvent e) -> {
                    try {
                        reg.getMethod("registerCapabilities", RegisterCapabilitiesEvent.class).invoke(null, e);
                    } catch (Exception ex) {
                        throw new IllegalStateException("CC capabilities registration failed", ex);
                    }
                });
            } catch (Exception e) {
                throw new IllegalStateException("CC capabilities registration failed", e);
            }
        }
        ee.extras.cable.CableCapSync.register(modBus, NeoForge.EVENT_BUS);
        CableEvents.register(NeoForge.EVENT_BUS);
        ee.extras.interaction.WireCancel.register(modBus);
        NeoForge.EVENT_BUS.addListener(PocketCharge::addTooltip);
        NeoForge.EVENT_BUS.addListener(BeltMotorItem::useWrench);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ee.extras.cable.CableCapRender.register(NeoForge.EVENT_BUS);
            ee.extras.motor.DriveTerminalsRenderer.register(NeoForge.EVENT_BUS);
            CableHud.register(modBus, NeoForge.EVENT_BUS);
            ee.extras.wire.client.WireClient.register(modBus, NeoForge.EVENT_BUS);
            LinesClient.register(modBus, NeoForge.EVENT_BUS);
            ee.extras.redstone.SignalsClient.register(NeoForge.EVENT_BUS);
            ee.extras.interaction.WireCancelClient.register(NeoForge.EVENT_BUS);
            LanternConversion.registerTooltip(NeoForge.EVENT_BUS);
            GeneratorClient.register(modBus);
            ElectricPressRenderer.register(modBus);
            ElectricMixerRenderer.register(modBus);
            ElectricDeployerRenderer.register(modBus);
            FluidDispenserRenderer.register(modBus);
            MeteringPumpRenderer.register(modBus);
            DistExecutor.unsafeCallWhenOn(Dist.CLIENT, () -> () -> {
                ee.extras.pcb.PcbClient.register(modBus);
                return null;
            });
            modBus.addListener((FMLClientSetupEvent e) -> WireFixCheck.log());
            WireDiag.register(NeoForge.EVENT_BUS);
        }
    }

    /** FE — только через заднюю грань (ту, которой блок стоит на конденсаторе или машине), как у преобразователя EE */
    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, CONVERTER_BE.get(), BidiConverterBlockEntity::energy);
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, FLUID_DISPENSER_BE.get(), FluidDispenserBlockEntity::input);
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, METERING_PUMP_BE.get(), MeteringPumpBlockEntity::port);
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ELECTRIC_DEPLOYER_BE.get(), (be, side) -> be.automation());
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, PcbItems.PCB_MACHINE_BE.get(), (be, side) -> be.items);
    }

    /** Во вкладку творческого режима Electro Energetics, рядом с остальной электрикой */
    private static void addToTab(BuildCreativeModeTabContentsEvent event) {
        if (!event.getTabKey().equals(CEECreativeTab.CREATIVE_TAB.getKey())) return;
        for (Kind<?> k : POWER) event.accept(k.item.get());
        AcBlocks.addToTab(event);
        event.accept(ee.extras.redstone.Signals.CONNECTOR_ITEM.get());
        event.accept(ee.extras.redstone.Signals.SPOOL.get());
        event.accept(ee.extras.redstone.Signals.SEGMENT.get());
        event.accept(BELT_MOTOR_ITEM.get());
        event.accept(ELECTRIC_PRESS_ITEM.get());
        event.accept(ELECTRIC_MIXER_ITEM.get());
        event.accept(ELECTRIC_DEPLOYER_ITEM.get());
        event.accept(FLUID_DISPENSER_ITEM.get());
        event.accept(METERING_PUMP_ITEM.get());
        event.accept(ee.extras.panel.PanelModules.SWITCH_ITEM.get());
        for (Supplier<? extends Item> item : new Supplier[] {KINETIC_GENERATOR_ITEM, CONVERTER_ITEM, CABLE_CONVERTER_ITEM,
                FOUR_CORE_TERMINATION_ITEM, PHASE_TAP_ITEM, DUPLEX_INSULATOR_ITEM, FOUR_CORE_INSULATOR_ITEM, FOUR_CORE_SPOOL, THIN_SPOOL, THIN_SINGLE_SPOOL, DECORATIVE_SINGLE_SPOOL, CABLE_CAP})
            event.accept(item.get());
        for (LineWire w : LineWire.values()) {
            if (w.wire != null) event.accept(w.wire.get());
            event.accept(w.spool.get());
        }
        event.accept(COMPUTER_INLET_ITEM.get());
        event.accept(POCKET_CHARGER_ITEM.get());
        if (ModList.get().isLoaded("computercraft")) {
            try {
                Class<?> reg = Class.forName("ee.extras.computer.PcbCcPortRegistration");
                reg.getMethod("addToTab", BuildCreativeModeTabContentsEvent.class).invoke(null, event);
            } catch (Exception e) {
                throw new IllegalStateException("CC creative tab item addition failed", e);
            }
        }
        event.accept(Tension.CLAMP_ITEM.get());
        event.accept(SOLAR_PANEL_ITEM.get());
        event.accept(ee.extras.wire.SurfaceWires.DUPLEX_ITEM.get());
        event.accept(ee.extras.wire.SurfaceWires.JUNCTION_BOX_ITEM.get());
        if (ModList.get().isLoaded("tfc")) {
            try {
                Class.forName("ee.extras.thermometer.Thermometer").getMethod("addToTab", net.minecraft.world.item.CreativeModeTab.Output.class).invoke(null, event);
            } catch (ReflectiveOperationException ignored) {
                // Класс Thermometer не скомпилирован (нет официального TFC в libs) — пропускаем
            }
        }
        PcbItems.addToTab(event);
        // EE 1.1.2 сам не кладёт во вкладку двухпроводной кабель и соединитель, а переменный ток — только с
        // showACContent (по умолчанию выключен). JEI и поиск творческого режима берут предметы из вкладок — без этого
        // их не найти, хотя рецепты есть. Дважды класть нельзя (исключение), поэтому — при тех же условиях, что у EE.
        event.accept(CEEBlocks.DUPLEX_WIRE_TERMINATION.asStack());
        event.accept(CEEItems.DUPLEX_WIRE_SPOOL.asStack());
        if (FMLEnvironment.dist == Dist.CLIENT && !CEEConfigs.client().showACContent.get()) {
            event.accept(CEEBlocks.THREE_PHASE_ALTERNATOR_BRUSHES.asStack());
            event.accept(CEEBlocks.SYNCHROSCOPE.asStack());
            event.accept(CEEBlocks.FREQUENCY_METER.asStack());
        }
    }
}
