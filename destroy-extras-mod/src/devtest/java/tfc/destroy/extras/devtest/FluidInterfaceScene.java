package tfc.destroy.extras.devtest;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import tfc.destroy.extras.fluids.FluidInterfaceBlock;
import tfc.destroy.extras.fluids.FluidInterfaceBlockEntity;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.stand.scene.Scene;

/** Клиент получает реальные результаты анализа и показывает колбы, четыре направления и диагностику. */
final class FluidInterfaceScene {
    private static BlockPos cell;
    private static BlockPos remainder;
    static Scene create() {
        Scene scene = new Scene("fluid-interface").origin(new BlockPos(0, 150, 0));
        scene.client("читаемый масштаб интерфейса", () -> {
            Minecraft.getInstance().options.guiScale().set(2);
            Minecraft.getInstance().resizeDisplay();
        });
        scene.server("площадка и реальные EE-провода", c -> {
            for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) {
                c.set(c.at(x, -1, z), Blocks.SMOOTH_STONE.defaultBlockState());
                for (int y = 0; y < 8; y++) c.set(c.at(x, y, z), Blocks.AIR.defaultBlockState());
            }
            cell = c.at(0, 0, 0);
            FluidInterfaceTest.setup(c.level(), cell);
            remainder = c.at(-3, 0, 0);
            c.set(remainder, tfc.destroy.extras.DestroyExtras.FLUID_INTERFACE_BLOCK.get().defaultBlockState());
            var small = (FluidInterfaceBlockEntity) c.level().getBlockEntity(remainder);
            small.port(Direction.WEST).fill(EtchingBathTest.solution(24, .024f),
                net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
            c.player().setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,
                new ItemStack(com.simibubi.create.AllItems.GOGGLES.get()));
            c.player().setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        });
        scene.until("клиент получил остаток меньше дозы", 300, () -> at(remainder) != null
            && at(remainder).input().getAmount() == 24 && at(remainder).status() == FluidInterfaceBlockEntity.Status.NEED_MORE_FLUID);
        scene.client("все грани используют настоящие текстуры", () -> {
            var state = current().getBlockState();
            var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            var quads = model.getQuads(state, null, net.minecraft.util.RandomSource.create(),
                net.neoforged.neoforge.client.model.data.ModelData.EMPTY, null);
            scene.check("у модели есть грани", !quads.isEmpty());
            scene.check("грани не используют missing texture", quads.stream().noneMatch(q ->
                q.getSprite().contents().name().getPath().equals("missingno")));
        });
        scene.gui(true).camera(-3, .65, 0, 2.3, 180, 20).ticks(40).shot("remainder");
        scene.server("ПКМ выливает остаток 24 мБ", c -> {
            var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(remainder), Direction.NORTH, remainder, false);
            c.level().getBlockState(remainder).useWithoutItem(c.level(), c.player(), hit);
        });
        scene.until("клиент получил пустой прибор после выливания", 200, () -> at(remainder) != null
            && at(remainder).input().isEmpty() && at(remainder).status() == FluidInterfaceBlockEntity.Status.EMPTY);
        scene.ticks(10).shot("remainder-poured");
        scene.ticks(20).server("нулевое питание", c -> FluidInterfaceTest.power(c.level(), 0));
        scene.ticks(20).server("неполная порция с автоматическим стартом", c -> FluidInterfaceTest.feed(c.level(), "auto"));
        scene.until("клиент получил ожидание питания", 300, () -> current() != null
            && current().status() == FluidInterfaceBlockEntity.Status.WAITING_FOR_POWER && current().input().getAmount() == 375);
        scene.server("анализ не идёт без питания", c -> FluidInterfaceTest.assertCase(c.level(), "waiting"));
        scene.gui(false).camera(0, .7, 0, 2.8, 180, 25).shot("input-waiting");
        scene.server("питание 120 В", c -> FluidInterfaceTest.power(c.level(), 120));
        scene.until("клиент получил именованный раствор", 400, () -> current() != null
            && current().status() == FluidInterfaceBlockEntity.Status.RECOGNISED
            && current().output().is(IdentifiedFluids.ETCHANT.get()) && current().output().getAmount() == 375);
        scene.server("анализ выдал точную порцию", c -> {
            FluidInterfaceTest.assertCase(c.level(), "pending");
            boolean rejected = false;
            try {
                FluidInterfaceTest.check(FluidInterfaceTest.entity(c.level()).output().getAmount() == 376,
                    "контроль объёма: 376 вместо 375");
            } catch (IllegalStateException expected) {
                rejected = true;
                System.out.println(expected.getMessage());
            }
            scene.check("контроль отклонил неверный объём", rejected);
        });
        for (Direction facing : new Direction[] {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            scene.server("ориентация " + facing, c -> c.set(cell,
                c.level().getBlockState(cell).setValue(FluidInterfaceBlock.FACING, facing)));
            scene.until("направление пришло клиенту " + facing, 200, () -> current() != null
                && current().getBlockState().getValue(FluidInterfaceBlock.FACING) == facing);
            scene.camera(0, .7, 0, 2.8, facing.getOpposite().toYRot(), 25).shot("output-" + facing.getSerializedName());
        }
        scene.gui(true).camera(0, .65, 0, 2.3, Direction.WEST.getOpposite().toYRot(), 20).ticks(50).shot("diagnostics");
        scene.server("полная выдача и слабый раствор", c -> {
            FluidInterfaceTest.assertCase(c.level(), "known");
            FluidInterfaceTest.feed(c.level(), "unknown");
        });
        scene.until("нераспознанный результат пришёл клиенту", 400, () -> current() != null
            && current().status() == FluidInterfaceBlockEntity.Status.UNRECOGNISED && current().output().getAmount() == 125);
        scene.gui(false).camera(0, .7, 0, 2.8, Direction.WEST.getOpposite().toYRot(), 25).shot("unrecognised");
        scene.server("выдача исходной смеси и минимальная порция", c -> {
            FluidInterfaceTest.assertCase(c.level(), "unknown");
            FluidInterfaceTest.feed(c.level(), "minimum");
        });
        scene.until("ровно 25 мБ распознаны клиентом", 400, () -> current() != null
            && current().status() == FluidInterfaceBlockEntity.Status.RECOGNISED && current().output().getAmount() == 25);
        scene.gui(true).camera(0, .65, 0, 2.3, Direction.WEST.getOpposite().toYRot(), 20).ticks(40).shot("minimum-dose");
        scene.server("выдача минимальной порции", c -> FluidInterfaceTest.assertCase(c.level(), "minimum"));
        scene.ticks(20);
        return scene;
    }
    private static FluidInterfaceBlockEntity current() {
        return at(cell);
    }
    private static FluidInterfaceBlockEntity at(BlockPos pos) {
        var level = Minecraft.getInstance().level;
        return level != null && pos != null && level.getBlockEntity(pos) instanceof FluidInterfaceBlockEntity e ? e : null;
    }
}
