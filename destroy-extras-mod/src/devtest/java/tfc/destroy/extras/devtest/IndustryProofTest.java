package tfc.destroy.extras.devtest;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.etching.EtchingBathBlockEntity;
import tfc.destroy.extras.etching.EtchingChemistry;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity;
import tfc.destroy.extras.recipe.EtchingRecipe;

/** Привязка протокола к JAR запущенной JVM. Старые блоки только читаются. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class IndustryProofTest {
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industryproof").requires(s -> s.hasPermission(2));
        for (String stage : List.of("versions", "legacy", "guard", "tank"))
            root.then(Commands.literal(stage).executes(c -> run(c.getSource(), stage)));
        event.getDispatcher().register(root);
    }

    private static void require(boolean value, String detail) {
        if (!value) throw new IllegalStateException(detail);
    }

    private static int run(CommandSourceStack source, String stage) {
        try {
            switch (stage) {
                case "versions" -> {
                    var mods = ModList.get();
                    for (String id : List.of("destroy_bridge", "destroy_extras", DestroyExtrasTest.MOD_ID,
                        "destroy", "tfc", "create", "ee_extras", "electroenergetics", "createdieselgenerators")) {
                        var file = mods.getModFileById(id).getFile().getFilePath();
                        var digest = MessageDigest.getInstance("SHA-256");
                        try (var in = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
                            in.transferTo(java.io.OutputStream.nullOutputStream());
                        }
                        var version = mods.getModContainerById(id).orElseThrow().getModInfo().getVersion();
                        source.sendSystemMessage(Component.literal("PROOF mod=" + id + " version=" + version
                            + " sha256=" + HexFormat.of().formatHex(digest.digest())));
                    }
                }
                case "legacy" -> legacy(source.getLevel());
                case "tank" -> source.sendSystemMessage(Component.literal("PROOF gas " + GasTankTest.guard(source.getLevel())));
                case "guard" -> guard(source.getLevel());
                default -> throw new IllegalArgumentException(stage);
            }
            source.sendSystemMessage(Component.literal("PROOF " + stage + " passed=1"));
            return 1;
        } catch (Exception | LinkageError error) {
            source.sendSystemMessage(Component.literal("PROOF ASSERTFAIL " + stage + " " + error));
            error.printStackTrace();
            return 0;
        }
    }

    private static void legacy(ServerLevel level) {
        var pos = new BlockPos(44, -55, 43);
        var m = (MetallurgicalProcessorBlockEntity) level.getBlockEntity(pos);
        require(!m.automationEnabled() && m.batches == 17 && m.progress == 0 && m.items.getSlots() == 5
            && ItemStack.matches(m.items.getStackInSlot(3), new ItemStack(DestroyExtras.CEMENT_COPPER.get(), 2))
            && FluidStack.matches(m.input.getFluid(), new FluidStack(Fluids.WATER, 137)), "legacy M13");
        for (int i = 0; i < 5; i++) if (i != 3) require(m.items.getStackInSlot(i).isEmpty(), "M13 slot " + i);
        for (var side : new Direction[] {null, Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH, Direction.UP, Direction.DOWN}) {
            var tank = side == Direction.NORTH ? m.reagent : side == Direction.EAST ? m.output
                : side == Direction.SOUTH ? m.secondaryOutput : m.input;
            require(level.getCapability(Capabilities.ItemHandler.BLOCK, pos, side) == m.items
                && level.getCapability(Capabilities.FluidHandler.BLOCK, pos, side) == tank, "M13 port " + side);
        }
        var bath = (EtchingBathBlockEntity) level.getBlockEntity(pos.west(2));
        require(bath.items.getSlots() == 6 && bath.batches == 11 && bath.progress == 0
            && FluidStack.matches(bath.spent.getFluid(), new FluidStack(Fluids.WATER, 391))
            && ItemStack.matches(bath.items.getStackInSlot(2), new ItemStack(DestroyExtras.RED_MUD.get(), 3)), "legacy bath");
        for (int i = 0; i < 6; i++) if (i != 2) require(bath.items.getStackInSlot(i).isEmpty(), "bath slot " + i);
    }

    private static void guard(ServerLevel level) {
        var bath = new EtchingBathBlockEntity(BlockPos.ZERO, DestroyExtras.ETCHING_BATH_BLOCK.get().defaultBlockState());
        var recipe = (EtchingRecipe)level.getRecipeManager().byKey(DestroyExtras.rl("etching/l1_board")).orElseThrow().value();
        var key = DestroyDataComponents.MIXTURE;
        var fresh = EtchingBathTest.solution(250, .036f);
        var named = IdentifiedFluids.identify(fresh);
        require(named.is(IdentifiedFluids.ETCHANT.get()) && recipe.acceptsFluid(fresh) && recipe.acceptsFluid(named)
            && !EtchingChemistry.spentEtchant(fresh, 250, 3).isEmpty(), "valid feed");
        require(!EtchingChemistry.canEtch(EtchingBathTest.solution(500, .012f), 250, 3)
            && EtchingChemistry.canEtch(EtchingBathTest.solution(500, .024f), 250, 3), "Fe per portion");
        for (var valid : List.of(fresh, named)) {
            for (String fault : List.of("unknown", "results", "duplicate", "phase", "nan")) {
                var bad = valid.copy();
                var tag = bad.get(key).copy();
                var parts = tag.getList("Contents", 10);
                var part = parts.getCompound(0).copy();
                switch (fault) {
                    case "unknown" -> {
                        part.putString("Molecule", "destroy:removed_1222");
                        parts.add(part);
                    }
                    case "results" -> {
                        var pending = new ListTag();
                        pending.add(new CompoundTag());
                        tag.put("Results", pending);
                    }
                    case "duplicate" -> parts.add(part);
                    case "phase" -> parts.getCompound(0).putFloat("Gaseous", -1);
                    case "nan" -> parts.getCompound(0).putFloat("Concentration", Float.NaN);
                }
                bad.set(key, tag);
                require(!recipe.acceptsFluid(bad) && EtchingChemistry.spentEtchant(bad, 250, 3).isEmpty(), fault);
                bath.input.setFluid(valid.copy());
                require(bath.fluids.fill(bad, SIMULATE) == 0 && bath.fluids.fill(bad, EXECUTE) == 0
                    && FluidStack.matches(bath.input.getFluid(), valid), "incoming " + fault);
                // Как после чтения старого NBT без проверки при заполнении. Доступен только возврат.
                bath.input.setFluid(bad.copy());
                require(bath.fluids.fill(valid, SIMULATE) == 0 && bath.fluids.fill(valid, EXECUTE) == 0
                    && bath.wasteOutlet.drain(250, EXECUTE).isEmpty()
                    && FluidStack.matches(bath.fluids.drain(250, EXECUTE), bad) && bath.input.isEmpty(), "stored " + fault);
            }
        }
    }
}
