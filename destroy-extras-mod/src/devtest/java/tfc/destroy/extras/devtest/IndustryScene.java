package tfc.destroy.extras.devtest;

import blusunrize.immersiveengineering.api.multiblocks.blocks.env.IMultiblockContext;
import blusunrize.immersiveengineering.api.multiblocks.blocks.logic.IMultiblockBE;
import blusunrize.immersiveengineering.common.blocks.multiblocks.IETemplateMultiblock;
import java.util.List;
import java.util.Objects;
import mezz.jei.common.Internal;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.model.data.ModelData;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.centrifuge.Centrifuge;
import tfc.destroy.extras.centrifuge.CentrifugeBlock;
import tfc.destroy.extras.column.Column;
import tfc.destroy.extras.reactor.ReactorLogic;
import tfc.destroy.extras.reactor.ReactorMultiblock;
import tfc.destroy.extras.reactor.Reactors;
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
            c.set(c.origin().offset(FRIDGE), tfc.destroy.extras.cold.Refrigerator.BLOCK.get().defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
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
        return scene.gui(true).ticks(100);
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
        checkGeometry(scene, FRIDGE, tfc.destroy.extras.cold.Refrigerator.BLOCK.get(), 1, 1);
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
        long expected = connection.getRecipeManager().getAllRecipesFor(SeparationRecipe.type()).stream()
            .filter(r -> machine.equals(r.value().machine()) && !r.value().inputs().isEmpty()).count();
        var manager = Internal.getJeiRuntime().getRecipeManager();
        var type = manager.getRecipeType(DestroyExtras.rl(machine)).orElseThrow();
        long pages = manager.createRecipeLookup(type).get().count();
        scene.check("Страницы JEI " + machine + " " + pages + "/" + expected, pages == expected && expected > 0);
    }
}
