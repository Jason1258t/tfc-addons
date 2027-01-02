package tfc.destroy.extras.devtest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.registry.CreateBuiltInRegistries;
import com.simibubi.create.content.kinetics.mechanicalArm.ArmBlockEntity;
import ee.extras.pcb.PcbItems;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingBathBlockEntity;
import tfc.destroy.extras.etching.EtchingChemistry;
import tfc.destroy.extras.recipe.EtchingRecipe;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** Приёмка реальных capability, ПКМ, точки механической руки, химии и сохранения. */
public final class EtchingBathTest {
    private static void check(boolean ok, String label) {
        if (!ok) throw new IllegalStateException("ETCHING FAIL " + label);
        System.out.println("ETCHING PASS " + label);
    }

    public static void commands(net.neoforged.neoforge.event.RegisterCommandsEvent event) {
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("etchingtest")
            .requires(source -> source.hasPermission(2)).executes(context -> {
                var level = context.getSource().getLevel();
                run(level, new BlockPos(0, -59, 0), net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level));
                context.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("ETCHING ALL PASS"), false);
                return 1;
            }).then(net.minecraft.commands.Commands.literal("industry").executes(context -> {
                try {
                    String result = industry(context.getSource().getLevel());
                    context.getSource().sendSystemMessage(net.minecraft.network.chat.Component.literal(result));
                    return 1;
                } catch (RuntimeException error) {
                    context.getSource().sendFailure(net.minecraft.network.chat.Component.literal("ASSERTFAIL " + error));
                    return 0;
                }
            })).then(net.minecraft.commands.Commands.literal("negative").executes(context -> {
                var level = context.getSource().getLevel();
                var pos = new BlockPos(0, -59, 0);
                level.setBlockAndUpdate(pos, DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState());
                var bath = (EtchingBathBlockEntity) level.getBlockEntity(pos);
                bath.fluids.fill(solution(100, .12f), FluidAction.EXECUTE);
                check(bath.input.getFluidAmount() == 101, "контроль: намеренно неверный объём 101 вместо 100");
                return 1;
            })));
    }

    /** Отдельный плоский мир. Готовый PE задан оснасткой, производство из чана здесь не проверяется. */
    private static String industry(ServerLevel level) {
        var table = ScrapCraftTest.TABLE;
        var recipes = level.getRecipeManager();
        var eeVersion = ModList.get().getModContainerById("ee_extras").orElseThrow().getModInfo().getVersion().toString();
        check(eeVersion.equals("2.31.0"), "EE Extras " + eeVersion);
        check(recipes.byKey(DestroyExtras.rl("industry/polymer_start")).orElseThrow().value()
            instanceof MetallurgyRecipe, "polymer_start");
        check(level.isEmptyBlock(table) && level.isEmptyBlock(table.east(2)) && level.isEmptyBlock(table.east(4)),
            "свободная площадка");
        for (int layer = 2; layer <= 3; layer++) {
            var id = DestroyExtras.rl("etching/l" + layer + "_board");
            var recipe = (EtchingRecipe) recipes.byKey(id).orElseThrow().value();
            var other = new ItemStack(PcbItems.PCB_DESIGN.get());
            ee.extras.pcb.PcbTopology.attach(other, M11Test.topology(layer == 2 ? 3 : 2));
            check(recipe.industrialLevel() == layer && recipe.input().amount() == 250
                && !recipe.validMask(other), id + " отклоняет чужой уровень");
            industrial(level, table.east(2 * (layer - 1)), layer);
        }

        level.setBlockAndUpdate(table, Blocks.CRAFTING_TABLE.defaultBlockState());
        var grid = new ArrayList<ItemStack>();
        for (int i = 0; i < 9; i++)
            grid.add(ScrapCraftTest.stack(i == 4 ? "destroy:polyethene" : "electroenergetics:copper_wire", 1));
        var wire = new ScrapCraftTest(level, m -> {}).takeCraft(
            ResourceLocation.parse("electroenergetics:crafting/insulated_wire"), grid, "electroenergetics:insulated_wire", 8);
        return "INDUSTRY ee=" + eeVersion + " l2=4 l3=4 rejected=2 wire=" + wire.getCount() + " passed=1";
    }

    public static ItemStack mask() {
        ItemStack mask = new ItemStack(PcbItems.L1_MASK.get());
        CompoundTag topology = new CompoundTag();
        topology.putInt("version", 1);
        topology.putInt("width", 8);
        topology.putInt("height", 8);
        topology.putIntArray("traces", new int[] {1, 2, 5, 8, 13, 21});
        mask.set(PcbItems.PCB_TOPOLOGY.get(), topology);
        return mask;
    }

    public static FluidStack solution(int amount, float iron) {
        return MixtureFluid.of(amount, new LegacyMixture()
            .addMolecule(DestroyMolecules.WATER, 50)
            .addMolecule(DestroyMolecules.IRON_III, iron)
            .addMolecule(DestroyMolecules.CHLORIDE, 3 * iron));
    }

    public static void run(ServerLevel level, BlockPos pos, ServerPlayer player) {
        level.setBlockAndUpdate(pos, DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState());
        var bath = (EtchingBathBlockEntity) level.getBlockEntity(pos);
        check(bath.maskState() == EtchingBathBlockEntity.PartState.MISSING, "пустой трафарет виден отдельно");
        check(bath.solutionState() == EtchingBathBlockEntity.PartState.MISSING, "пустой раствор виден отдельно");
        bath.input.setFluid(solution(250, .01f));
        check(bath.solutionState() == EtchingBathBlockEntity.PartState.LOW_IRON,
            "слабый Fe(III) определяется без платы и трафарета");
        bath.input.setFluid(solution(100, .12f));
        check(bath.solutionState() == EtchingBathBlockEntity.PartState.LOW_VOLUME, "мало раствора без комплекта");
        bath.input.setFluid(solution(250, .12f));
        check(bath.solutionState() == EtchingBathBlockEntity.PartState.READY, "раствор готов без комплекта");
        bath.items.setStackInSlot(1, new ItemStack(PcbItems.L1_MASK.get()));
        check(bath.maskState() == EtchingBathBlockEntity.PartState.INVALID, "пустая маска без рисунка отклонена отдельно");
        bath.items.setStackInSlot(1, mask());
        check(bath.maskState() == EtchingBathBlockEntity.PartState.READY, "трафарет готов без заготовки");
        bath.items.setStackInSlot(1, ItemStack.EMPTY);
        bath.items.setStackInSlot(0, new ItemStack(PcbItems.L1_BOARD_BLANK.get()));
        check(bath.boardState(0) == EtchingBathBlockEntity.PartState.READY
            && bath.boardState(1) == EtchingBathBlockEntity.PartState.MISSING, "каждое место платы независимо");
        bath.items.setStackInSlot(0, new ItemStack(PcbItems.L1_BOARD.get()));
        check(bath.boardState(0) == EtchingBathBlockEntity.PartState.FINISHED, "готовая плата отличается от заготовки");
        bath.spent.setFluid(solution(3900, .01f));
        check(bath.spentState() == EtchingBathBlockEntity.PartState.FULL, "отработка блокирует только при нехватке объёма партии");
        bath.spent.setFluid(FluidStack.EMPTY);
        bath.input.setFluid(FluidStack.EMPTY);
        bath.items.setStackInSlot(0, ItemStack.EMPTY);
        bath.items.setStackInSlot(0, new ItemStack(PcbItems.L3_PREPARED_BLANK.get()));
        bath.items.setStackInSlot(3, new ItemStack(PcbItems.L1_BOARD_BLANK.get()));
        bath.items.setStackInSlot(1, mask());
        check(bath.boardState(0) == EtchingBathBlockEntity.PartState.INCOMPATIBLE
            && bath.boardState(1) == EtchingBathBlockEntity.PartState.READY,
            "смешанный комплект: L1-трафарет подходит только месту L1");
        bath.input.setFluid(solution(250, .03f));
        check(bath.solutionState() == EtchingBathBlockEntity.PartState.READY
            && Math.abs(bath.requiredConcentration() - .024f) < .000001f,
            "раствор проверяется для совместимой L1, а не первой L3");
        var designL3 = new ItemStack(PcbItems.PCB_DESIGN.get());
        ee.extras.pcb.PcbTopology.attach(designL3, M11Test.topology(3));
        bath.items.setStackInSlot(1, designL3);
        bath.items.setStackInSlot(0, new ItemStack(PcbItems.L2_PREPARED_BLANK.get()));
        check(bath.maskState() == EtchingBathBlockEntity.PartState.INCOMPATIBLE
            && bath.boardState(0) == EtchingBathBlockEntity.PartState.INCOMPATIBLE,
            "L3-чертёж и L2-заготовка несовместимы по компонентам");
        bath.items.setStackInSlot(0, ItemStack.EMPTY);
        bath.items.setStackInSlot(3, ItemStack.EMPTY);
        bath.items.setStackInSlot(1, ItemStack.EMPTY);
        bath.input.setFluid(FluidStack.EMPTY);
        for (Direction side : Direction.values()) {
            var cap = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, side);
            check(cap != null && cap.fill(solution(100, 0.12f), FluidAction.EXECUTE) == 100,
                "подача с " + side);
        }
        double moles = EtchingChemistry.moles(bath.input.getFluid(), DestroyMolecules.IRON_III);
        check(bath.fluids.fill(solution(200, 0.24f), FluidAction.SIMULATE) == 200
            && bath.input.getFluidAmount() == 600, "симуляция смешивания не меняет бак");
        bath.fluids.fill(solution(200, 0.24f), FluidAction.EXECUTE);
        check(bath.input.getFluidAmount() == 800
            && Math.abs(EtchingChemistry.moles(bath.input.getFluid(), DestroyMolecules.IRON_III) - moles - 48) < .01,
            "смешивание сохраняет объём и вещество");
        bath.spent.setFluid(solution(250, 0.01f));
        check(bath.fluids.drain(100, FluidAction.SIMULATE).getAmount() == 100
            && bath.spent.getFluidAmount() == 250, "симуляция откачки");
        bath.fluids.drain(100, FluidAction.EXECUTE);
        check(bath.spent.getFluidAmount() == 150 && bath.input.getFluidAmount() == 800, "приоритет отработки");
        bath.spent.setFluid(FluidStack.EMPTY);
        bath.input.setFluid(FluidStack.EMPTY);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        level.getBlockState(pos).useItemOn(player.getMainHandItem(), level, player, InteractionHand.MAIN_HAND, hit);
        check(bath.input.getFluidAmount() == 1000, "ПКМ ведром как у чаши Create");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(PcbItems.L1_BOARD_BLANK.get()));
        level.getBlockState(pos).useItemOn(player.getMainHandItem(), level, player, InteractionHand.MAIN_HAND, hit);
        check(bath.items.getStackInSlot(0).is(PcbItems.L1_BOARD_BLANK.get()), "ПКМ заготовкой");
        bath.items.setStackInSlot(1, mask());
        for (int i = 0; i < 450; i++) bath.tick();
        check(bath.batches == 0 && bath.input.getFluidAmount() == 1000 && bath.progress == 0,
            "неподходящий раствор не расходуется");
        bath.input.setFluid(solution(4000, 0.12f));
        check(bath.fluids.fill(solution(100, .12f), FluidAction.EXECUTE) == 0
            && bath.input.getFluidAmount() == 4000, "переполнение отклонено");
        level.setBlockAndUpdate(pos.east(2), AllBlocks.MECHANICAL_ARM.getDefaultState());
        var arm = (ArmBlockEntity) level.getBlockEntity(pos.east(2));
        var type = CreateBuiltInRegistries.ARM_INTERACTION_POINT_TYPE.get(DestroyExtras.rl("etching_bath"));
        check(type != null && type.canCreatePoint(level, pos, bath.getBlockState()), "ванна выбирается механической рукой");
        var point = type.createPoint(level, pos, bath.getBlockState());
        check(point.extract(arm, 0, false).isEmpty() && point.extract(arm, 1, false).isEmpty(),
            "рука не крадёт заготовку и маску");
        ItemStack boards = new ItemStack(PcbItems.L1_BOARD_BLANK.get(), 3);
        check(point.insert(arm, boards, true).isEmpty() && bath.items.getStackInSlot(3).isEmpty(), "симуляция руки");
        check(point.insert(arm, boards, false).isEmpty(), "рука размещает ещё три платы");
        check(point.insert(arm, new ItemStack(PcbItems.L1_BOARD_BLANK.get()), false).getCount() == 1, "пятой плате нет места");
        bath.spent.setFluid(solution(4000, .01f));
        for (int i = 0; i < 450; i++) bath.tick();
        check(bath.batches == 0 && bath.input.getFluidAmount() == 4000, "полная отработка блокирует расход");
        bath.spent.setFluid(FluidStack.EMPTY);
        for (int slot : EtchingBathBlockEntity.BOARD_SLOTS) {
            bath.items.setStackInSlot(1, mask());
            for (int i = 0; i < 450 && !bath.items.getStackInSlot(slot).is(PcbItems.L1_BOARD.get()); i++) bath.tick();
            check(bath.items.getStackInSlot(slot).is(PcbItems.L1_BOARD.get()), "рецепт на месте " + slot);
        }
        check(bath.batches == 4 && bath.input.getFluidAmount() == 3000 && bath.spent.getFluidAmount() == 1000,
            "четыре рецепта: 1000 мБ без потерь");
        check(Math.abs(EtchingChemistry.moles(bath.spent.getFluid(), DestroyMolecules.COPPER_II) - 12) < .01,
            "медь сохраняется в отработке");
        var saved = bath.saveWithFullMetadata(level.registryAccess());
        level.removeBlockEntity(pos);
        var restored = new EtchingBathBlockEntity(pos, bath.getBlockState());
        level.setBlockEntity(restored);
        restored.loadWithComponents(saved, level.registryAccess());
        check(restored.items.getSlots() == 6 && restored.input.getFluidAmount() == 3000
            && restored.spent.getFluidAmount() == 1000 && restored.items.getStackInSlot(5).is(PcbItems.L1_BOARD.get()),
            "сохранение четырёх плат и двух баков");
        for (int slot : EtchingBathBlockEntity.BOARD_SLOTS) {
            check(point.extract(arm, slot, true).is(PcbItems.L1_BOARD.get())
                && point.extract(arm, slot, false).is(PcbItems.L1_BOARD.get()), "рука забирает готовую плату " + slot);
        }
        // После проверки остаётся наглядный стенд с четырьмя вертикальными платами.
        for (int slot : EtchingBathBlockEntity.BOARD_SLOTS)
            restored.items.setStackInSlot(slot, new ItemStack(PcbItems.L1_BOARD_BLANK.get()));
        restored.items.setStackInSlot(1, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        industrial(level, pos.west(3), 2);
        industrial(level, pos.west(5), 3);
        System.out.println("ETCHING ALL PASS");
    }
    private static void industrial(ServerLevel level, BlockPos pos, int pcbLevel) {
        level.setBlockAndUpdate(pos, DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState());
        var bath = (EtchingBathBlockEntity) level.getBlockEntity(pos);
        ItemStack design = new ItemStack(PcbItems.PCB_DESIGN.get());
        ee.extras.pcb.PcbTopology.attach(design, M11Test.topology(pcbLevel));
        var expected = design.get(PcbItems.PCB_TOPOLOGY.get()).copy();
        bath.items.setStackInSlot(1, design);
        for (int slot : EtchingBathBlockEntity.BOARD_SLOTS)
            bath.items.setStackInSlot(slot, new ItemStack(pcbLevel == 2 ? PcbItems.L2_PREPARED_BLANK.get() : PcbItems.L3_PREPARED_BLANK.get()));
        bath.input.setFluid(solution(1000, .12f));
        for (int i = 0; i < 3300; i++) bath.tick();
        check(bath.batches == 4 && bath.input.isEmpty() && bath.spent.getFluidAmount() == 1000,
            "L" + pcbLevel + ": четыре платы из одного бака");
        check(ItemStack.isSameItemSameComponents(bath.items.getStackInSlot(1), design)
            && bath.items.getStackInSlot(1).getCount() == 1, "L" + pcbLevel + ": общий чертёж не расходуется");
        for (int slot : EtchingBathBlockEntity.BOARD_SLOTS)
            check(bath.items.getStackInSlot(slot).is(pcbLevel == 2 ? PcbItems.L2_ETCHED_BOARD.get() : PcbItems.L3_ETCHED_BOARD.get())
                && expected.equals(bath.items.getStackInSlot(slot).get(PcbItems.PCB_TOPOLOGY.get())),
                "L" + pcbLevel + ": топология и via на месте " + slot);
        level.removeBlock(pos, false);
    }

}
