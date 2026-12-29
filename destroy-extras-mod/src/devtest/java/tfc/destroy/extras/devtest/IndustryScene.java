package tfc.destroy.extras.devtest;

import blusunrize.immersiveengineering.api.multiblocks.blocks.env.IMultiblockContext;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import blusunrize.immersiveengineering.common.blocks.multiblocks.IETemplateMultiblock;
import com.george_vi.electroenergetics.CEEBlocks;
import com.george_vi.electroenergetics.CEEWireTypes;
import com.george_vi.electroenergetics.content.creative_battery.CreativeBatteryDevice;
import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import com.george_vi.electroenergetics.foundation.nodes.InWorldNode;
import com.george_vi.electroenergetics.simulation.infrastructure.InfrastructureSavedData;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.common.Internal;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.dries007.tfc.util.calendar.Calendars;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import petrolpark.mc.destroy.DestroyDataComponents;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.centrifuge.Centrifuge;
import tfc.destroy.extras.centrifuge.CentrifugeBlock;
import tfc.destroy.extras.centrifuge.CentrifugeBlockEntity;
import tfc.destroy.extras.cold.Refrigerator;
import tfc.destroy.extras.cold.RefrigeratorBlockEntity;
import tfc.destroy.extras.column.Column;
import tfc.destroy.extras.reactor.ReactorLogic;
import tfc.destroy.extras.reactor.ReactorMultiblock;
import tfc.destroy.extras.reactor.Reactors;
import tfc.destroy.extras.separation.MixtureSeparation;
import tfc.destroy.extras.separation.SeparationRecipe;
import tfc.stand.scene.Scene;

/** Встроенный сервер собирает машины. Проверки видимости читают только состояние клиентского мира. */
final class IndustryScene {
    private static final BlockPos BASIC = new BlockPos(-2, 0, 0);
    private static final BlockPos UV = new BlockPos(2, 0, 0);
    private static final BlockPos TOWER = new BlockPos(7, 0, 0);
    private static final BlockPos FRIDGE = new BlockPos(-9, 0, 0);
    private static final BlockPos ROTOR = new BlockPos(-7, 0, 0);

    private IndustryScene() {}

    static Scene create() {
        var scene = new Scene("industry-wave").area(15, 11);
        scene.server("Сборка двух реакторов IE, колонны и центрифуги", c -> {
            form(c, BASIC, ReactorMultiblock.CELL, Reactors.BASIC);
            form(c, UV, ReactorMultiblock.CELL, Reactors.UV);
            form(c, TOWER, Column.CELL, Column.TOWER);
            c.set(c.origin().offset(ROTOR), Centrifuge.BLOCK.get().defaultBlockState()
                .setValue(CentrifugeBlock.FACING, Direction.SOUTH));
            c.set(c.origin().offset(FRIDGE), Refrigerator.BLOCK.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
            mount(c, BASIC, "heater", "compressor");
            mount(c, UV, "cooler", "vacuum");
        });
        scene.until("Клиент видит четыре установленных модуля", 400, () ->
            visible(scene, BASIC, "heater", "compressor") && visible(scene, UV, "cooler", "vacuum"));
        scene.gui(false).camera(0, 1, -.5, 6, 168, 19).shot("mounted");
        scene.camera(-2, 1, -.5, 3.6, 155, 22).shot("basic");
        scene.camera(2, 1, -.5, 3.6, 155, 22).shot("uv");
        scene.server("Снять кассеты через обработчик Shift+ПКМ", c -> {
            unmount(c, BASIC, Reactors.BASIC);
            unmount(c, UV, Reactors.UV);
        });
        scene.until("На клиенте освободились четыре гнезда", 300, () ->
            visible(scene, BASIC, null, null) && visible(scene, UV, null, null));
        scene.camera(0, 1, -.5, 6, 168, 19).shot("empty");
        scene.server("Поменять комплектацию", c -> {
            mount(c, BASIC, "cooler", "vacuum");
            mount(c, UV, "cooler", "compressor");
        });
        scene.until("Клиент видит замену", 300, () ->
            visible(scene, BASIC, "cooler", "vacuum") && visible(scene, UV, "cooler", "compressor"));
        scene.ticks(10).shot("replacement");
        scene.camera(7, 3, -1, 7.8, 157, 17).shot("column");
        scene.camera(-7, .55, 0, 2.3, 151, 28).shot("centrifuge");
        scene.camera(-9, .55, 0, 2.3, 153, 22).shot("fridge");
        scene.client("Загруженные модели и геометрия IE", () -> checkModels(scene));
        poweredMachines(scene);
        return scene.gui(true).ticks(100);
    }

    private static void voltage(Scene.Ctx c, BlockPos offset, int volts) {
        var devices = DevicesSavedData.load(c.level());
        var battery = Objects.requireNonNull(devices.getDevice(c.origin().offset(offset).north(3), CreativeBatteryDevice.class));
        battery.voltage = volts;
        battery.acFrequency = 0;
        devices.setDirty();
    }

    private static void wireAndLoad(Scene.Ctx c) {
        for (var offset : List.of(ROTOR, FRIDGE)) {
            var machine = c.origin().offset(offset);
            var battery = machine.north(3);
            if (!c.level().isEmptyBlock(battery)) throw new IllegalStateException("Занято место источника " + battery);
            c.set(battery, CEEBlocks.CREATIVE_BATTERY.getDefaultState());
            for (var node : List.of(battery, machine)) {
                var state = c.level().getBlockState(node);
                ((ElectricalDeviceBlock<?>) state.getBlock()).ensureNodesExist(c.level(), node, state);
            }
            voltage(c, offset, 0);
            for (int i = 0; i < 2; i++) InfrastructureSavedData.load(c.level()).connect(
                new InWorldNode(i, battery), new InWorldNode(i, machine), CEEWireTypes.COPPER.get());
        }
        var input = Objects.requireNonNull(c.level().getCapability(Capabilities.FluidHandler.BLOCK,
            c.origin().offset(ROTOR), Direction.UP));
        var feed = MixtureSeparation.example();
        if (feed.getAmount() != 1000 || input.fill(feed, FluidAction.EXECUTE) != 1000)
            throw new IllegalStateException("Не принята литровая порция смеси");
        var shelves = Objects.requireNonNull(c.level().getCapability(Capabilities.ItemHandler.BLOCK,
            c.origin().offset(FRIDGE), Direction.UP));
        var cheese = FoodCapability.setCreationDate(new ItemStack(BuiltInRegistries.ITEM.get(
            ResourceLocation.parse("tfc:food/cheese"))), Math.max(0, Calendars.SERVER.getTicks() - 1000));
        if (cheese.isEmpty() || !shelves.insertItem(0, cheese, false).isEmpty())
            throw new IllegalStateException("Не удалось положить сыр");
    }

    private static CentrifugeBlockEntity rotor(Scene scene) {
        return (CentrifugeBlockEntity) Minecraft.getInstance().level.getBlockEntity(scene.origin().offset(ROTOR));
    }

    private static boolean lit(Scene scene) {
        return Minecraft.getInstance().level.getBlockState(scene.origin().offset(FRIDGE)).getValue(BlockStateProperties.LIT);
    }

    // Эти углы читает CentrifugeRenderer. Фаза меняется и между сетевыми пакетами.
    private record Sample(float angle, int progress) {
        static Sample read(CentrifugeBlockEntity be) { return new Sample(be.angle(0) % 360, be.progress()); }
    }

    private static void poweredMachines(Scene scene) {
        scene.server("Две цепи EE, смесь Destroy и свежий сыр", IndustryScene::wireAndLoad);
        scene.camera(-7, .65, 0, 1.95, 155, 48);
        scene.until("Смесь в центрифуге, обе цепи без напряжения", 150, () ->
            rotor(scene).port(Direction.UP).getFluidInTank(0).getAmount() == 1000
                && rotor(scene).progress() == 0 && !rotor(scene).running() && !lit(scene));
        scene.server("Ротор 240 В и холодильник 120 В", IndustryScene::supply);
        scene.until("Клиент видит вращение и охлаждение", 200, () ->
            rotor(scene).running() && rotor(scene).progress() > 0 && lit(scene));
        Sample[] start = new Sample[1], paused = new Sample[1];
        scene.client("Начальная фаза", () -> start[0] = Sample.read(rotor(scene)));
        scene.shot("rotor-on");
        scene.until("Продвижение партии и поворот чаши", 60, () -> {
            var be = rotor(scene);
            var next = Sample.read(be);
            if (!be.running() || next.progress() <= start[0].progress() || (next.angle() - start[0].angle()) % 90 == 0) return false;
            scene.check("Ротор EE " + start[0] + " → " + next, be.angle(.5f) - be.angle(0) == 9f);
            return true;
        }).shot("rotor-turn");
        scene.server("Проверить EE и отключить обе цепи", c -> {
            var be = (CentrifugeBlockEntity) c.level().getBlockEntity(c.origin().offset(ROTOR));
            var fridge = (RefrigeratorBlockEntity) c.level().getBlockEntity(c.origin().offset(FRIDGE));
            if (!be.running() || !be.device().hasWorkingPower() || !fridge.cooling() || !fridge.device().hasWorkingPower())
                throw new IllegalStateException("Нет рабочего питания на сервере");
            voltage(c, ROTOR, 0);
            voltage(c, FRIDGE, 0);
        });
        scene.until("Пауза и погасший индикатор", 150, () ->
            !rotor(scene).running() && rotor(scene).progress() > 0 && !lit(scene));
        scene.client("Фаза остановленного ротора", () -> paused[0] = Sample.read(rotor(scene)));
        scene.ticks(23).client("Без EE чаша и партия неподвижны", () -> {
            var be = rotor(scene);
            var next = Sample.read(be);
            scene.check("Пауза EE " + paused[0] + " → " + next, !lit(scene) && !be.running()
                && paused[0].equals(next) && be.angle(0) == be.angle(.5f)
                && be.port(Direction.UP).getFluidInTank(0).getAmount() == 1000 && be.batches() == 0);
        }).shot("rotor-off");
        scene.server("Сверить паузу с сервером и возобновить питание", c -> {
            var be = (CentrifugeBlockEntity) c.level().getBlockEntity(c.origin().offset(ROTOR));
            var fridge = (RefrigeratorBlockEntity) c.level().getBlockEntity(c.origin().offset(FRIDGE));
            if (be.running() || be.device().hasWorkingPower() || fridge.cooling() || fridge.device().hasWorkingPower()
                || !paused[0].equals(Sample.read(be)))
                throw new IllegalStateException("Серверная пауза расходится с клиентом");
            supply(c);
        });
        scene.until("Ротор продолжил партию, индикатор снова горит", 150, () ->
            rotor(scene).running() && rotor(scene).progress() > paused[0].progress() && lit(scene));
        scene.camera(-9, .55, 0, 2.3, 153, 22)
            .check("Холодильник LIT", () -> lit(scene)).shot("fridge-lit");
        scene.until("Клиент получил продукты разделения", 500, () ->
            !rotor(scene).running() && rotor(scene).batches() == 1);
        scene.client("Проверка выходов центрифуги", () -> {
            var be = rotor(scene);
            var side = be.port(Direction.SOUTH).getFluidInTank(0);
            var bottom = be.port(Direction.DOWN).getFluidInTank(0);
            scene.check("Выходы " + side.getHoverName().getString() + " " + side.getAmount() + " + "
                + bottom.getHoverName().getString() + " " + bottom.getAmount(), be.port(Direction.UP).getFluidInTank(0).isEmpty()
                && be.progress() == 0 && products(side, bottom));
        });
        scene.server("Выключить источники", c -> {
            voltage(c, ROTOR, 0);
            voltage(c, FRIDGE, 0);
        });
    }

    private static void supply(Scene.Ctx c) {
        voltage(c, ROTOR, 240);
        voltage(c, FRIDGE, 120);
    }

    private static boolean products(FluidStack side, FluidStack bottom) {
        return BuiltInRegistries.FLUID.getKey(side.getFluid()).equals(DestroyExtras.rl("process_water"))
            && BuiltInRegistries.FLUID.getKey(bottom.getFluid()).equals(DestroyExtras.rl("fraction"))
            && side.getAmount() == 500 && bottom.getAmount() == 500
            && side.get(DestroyDataComponents.MIXTURE) != null && bottom.get(DestroyDataComponents.MIXTURE) != null;
    }

    private static void form(Scene.Ctx c, BlockPos offset, BlockPos master, IETemplateMultiblock template) {
        BlockPos at = c.origin().offset(offset);
        for (var part : template.getStructure(c.level()))
            c.set(at.offset(part.pos().subtract(master)), part.state());
        if (!template.createStructure(c.level(), at, Direction.SOUTH, null))
            throw new IllegalStateException("Не собрана машина в " + at);
    }

    private static ItemStack module(String id) {
        return id == null ? ItemStack.EMPTY :
            new ItemStack(BuiltInRegistries.ITEM.get(DestroyExtras.rl("reactor_" + id)));
    }

    private static void mount(Scene.Ctx c, BlockPos offset, String left, String right) {
        var slots = Objects.requireNonNull(c.level().getCapability(Capabilities.ItemHandler.BLOCK,
            c.origin().offset(offset), Direction.SOUTH));
        if (!slots.insertItem(1, module(left), false).isEmpty() || !slots.insertItem(2, module(right), false).isEmpty())
            throw new IllegalStateException("Не установлены модули " + offset);
    }

    @SuppressWarnings("unchecked")
    private static void unmount(Scene.Ctx c, BlockPos offset, ReactorMultiblock template) {
        BlockPos at = c.origin().offset(offset);
        var be = (IMultiblockBE<?>) c.level().getBlockEntity(at);
        var context = (IMultiblockContext<ReactorLogic.State>) be.getHelper().getContext();
        var player = c.player();
        var original = player.getMainHandItem();
        boolean shifted = player.isShiftKeyDown();
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            player.setShiftKeyDown(true);
            for (int x : List.of(0, 2)) {
                var socket = new BlockPos(x, 1, 1);
                var pos = at.offset(socket.subtract(ReactorMultiblock.CELL));
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
                template.registration.logic().click(context, socket, player, InteractionHand.MAIN_HAND, hit, false);
                // Инвентарь игрока может положить возвращённую кассету прямо в выбранную ячейку.
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            }
        } finally {
            player.setShiftKeyDown(shifted);
            player.setItemInHand(InteractionHand.MAIN_HAND, original);
        }
    }

    private static boolean visible(Scene scene, BlockPos offset, String left, String right) {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(scene.origin().offset(offset)) instanceof IMultiblockBE<?> be
            && be.getHelper().getState() instanceof ReactorLogic.State state
            && ItemStack.matches(state.thermalDisplay(), module(left)) && ItemStack.matches(state.pressureDisplay(), module(right));
    }

    private static void checkModels(Scene scene) {
        var mc = Minecraft.getInstance();
        checkGeometry(scene, BASIC, Reactors.BASIC.registration.block().get(), 2, 2);
        checkGeometry(scene, UV, Reactors.UV.registration.block().get(), 2, 2);
        checkGeometry(scene, TOWER, Column.TOWER.registration.block().get(), 6, 3);
        checkGeometry(scene, FRIDGE, Refrigerator.BLOCK.get(), 1, 1);
        checkGeometry(scene, ROTOR, Centrifuge.BLOCK.get(), 1, 1);
        var manager = mc.getModelManager();
        var rotor = manager.getModel(ModelResourceLocation.standalone(DestroyExtras.rl("block/centrifuge/inner")));
        scene.check("Загружен отдельный ротор", rotor != manager.getMissingModel()
            && !rotor.getQuads(null, null, RandomSource.create(), ModelData.EMPTY, null).isEmpty());
        for (String id : List.of("reactor_heater", "reactor_vacuum", "reactor_compressor", "reactor_cooler",
                                "column_controller", "centrifuge", "refrigerator")) {
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(DestroyExtras.rl(id)));
            scene.check("Предмет " + id, !stack.isEmpty() && mc.getItemRenderer().getModel(stack, mc.level, mc.player, 0)
                != manager.getMissingModel());
        }
    }

    private static void checkGeometry(Scene scene, BlockPos offset, Block block, int height, int depth) {
        var mc = Minecraft.getInstance();
        var origin = scene.origin().offset(offset);
        int radius = depth == 1 ? 0 : 1;
        int count = 0, quads = 0;
        for (var p : BlockPos.betweenClosed(origin.offset(-radius, 0, 1 - depth), origin.offset(radius, height - 1, 0))) {
            var state = mc.level.getBlockState(p);
            if (!state.is(block)) continue;
            var model = mc.getBlockRenderer().getBlockModel(state);
            if (model == mc.getModelManager().getMissingModel()) continue;
            var data = model.getModelData(mc.level, p, state, ModelData.EMPTY);
            quads += model.getQuads(state, null, RandomSource.create(), data, null).size();
            count++;
        }
        scene.check(block.getDescriptionId() + " · ячеек " + count + " · граней " + quads,
            count == (2 * radius + 1) * depth * height && quads > 0);
    }

    static void checkRecipes(Scene scene, String machine) {
        var connection = Objects.requireNonNull(Minecraft.getInstance().getConnection());
        var expected = connection.getRecipeManager().getAllRecipesFor(SeparationRecipe.type()).stream()
            .filter(r -> machine.equals(r.value().machine()) && !r.value().inputs().isEmpty())
            .map(r -> r.id()).collect(Collectors.toSet());
        var type = Internal.getJeiRuntime().getRecipeManager().getRecipeType(DestroyExtras.rl(machine)).orElseThrow();
        checkPages(scene, machine, type, expected);
    }

    private static <T> void checkPages(Scene scene, String machine, RecipeType<T> type,
                                       Set<ResourceLocation> expected) {
        var manager = Internal.getJeiRuntime().getRecipeManager();
        var category = manager.getRecipeCategory(type);
        var pages = manager.createRecipeLookup(type).get().toList();
        var ids = pages.stream().map(category::getRegistryName).collect(Collectors.toSet());
        var exampleId = DestroyExtras.rl("separation/example_" + machine);
        scene.check("Страницы JEI " + machine + " " + pages.size() + "/" + expected.size() + " + 1",
            !expected.isEmpty() && pages.size() == expected.size() + 1 && ids.size() == pages.size()
                && ids.containsAll(expected) && ids.contains(exampleId) && !expected.contains(exampleId));
        var demo = pages.stream().filter(page -> exampleId.equals(category.getRegistryName(page))).findFirst().orElseThrow();
        var ingredients = manager.getRecipeIngredients(category, demo);
        var outputs = ingredients.getIngredients(RecipeIngredientRole.OUTPUT).stream()
            .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow()).toList();
        var names = outputs.stream().map(f -> f.getHoverName().getString() + " " + f.getAmount()).toList();
        scene.check("Динамическое разделение JEI " + machine + " " + names, machine.equals("centrifuge")
            ? outputs.size() == 2 && products(outputs.get(0), outputs.get(1))
                && FluidStack.matches(outputs.get(0), rotor(scene).port(Direction.SOUTH).getFluidInTank(0))
                && FluidStack.matches(outputs.get(1), rotor(scene).port(Direction.DOWN).getFluidInTank(0))
            : outputs.size() == 3 && outputs.get(0).getAmount() == 250 && outputs.get(1).getAmount() == 500
                && outputs.get(2).getAmount() == 250 && outputs.stream().map(f -> BuiltInRegistries.FLUID.getKey(f.getFluid()))
                    .toList().equals(List.of(DestroyExtras.rl("toluene"), DestroyExtras.rl("process_water"), DestroyExtras.rl("ethanol"))));
    }
}
