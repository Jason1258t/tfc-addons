package tfc.destroy.extras.devtest;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyGenericReactions.CYANIDE_NUCLEOPHILIC_ADDITION;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

import java.util.List;
import java.util.Objects;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import petrolpark.mc.destroy.DestroyBlocks;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.LegacySpecies;
import petrolpark.mc.destroy.chemistry.legacy.genericreaction.GenericReactant;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyReactions;
import petrolpark.mc.destroy.chemistry.legacy.index.group.CarbonylGroup;
import petrolpark.mc.destroy.core.chemistry.vat.VatControllerBlock;
import petrolpark.mc.destroy.core.chemistry.vat.VatControllerBlockEntity;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.fluids.ProcessFraction;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Новый пустой мир. Только выходы рецептов колонны, никаких заданных концентраций или записи в баки. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class PolymerStartTest {
    private static final BlockPos VAT = new BlockPos(8, -54, 9);
    private static final List<String> STEPS = List.of("build", "gas", "water", "read");
    private static final List<String> RAW = List.of("empty", "raw", "balance", "observe");

    private static final List<String> WET = List.of("vessel", "prime", "inject", "measure");

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industrypolymer").requires(s -> s.hasPermission(2));
        for (String stage : java.util.stream.Stream.of(STEPS, RAW, WET).flatMap(List::stream).toList()) root.then(Commands.literal(stage).executes(c -> run(c.getSource(), stage)));
        event.getDispatcher().register(root);
    }

    private static void require(boolean valid, String why) {
        if (!valid) throw new IllegalStateException(why);
    }

    private static int run(CommandSourceStack source, String stage) {
        try {
            var level = source.getLevel();
            var storage = level.getServer().getCommandStorage();
            var id = DestroyExtras.rl("test/polymer");
            var state = storage.get(id).copy();
            boolean rawPath = RAW.contains(stage);
            boolean wetPath = WET.contains(stage);
            int step = (wetPath ? WET : rawPath ? RAW : STEPS).indexOf(stage);
            if (step == 0) state.putBoolean("WetPath", wetPath);
            require(state.getBoolean("WetPath") == wetPath, "wrong scenario");
            if (step == 0) state.putBoolean("RawPath", rawPath);
            require(state.getBoolean("RawPath") == rawPath, "wrong scenario");
            require(level == level.getServer().overworld() && state.getInt("Step") == step, stage);
            if (step > 0) require(level.getGameTime() > state.getLong("Tick"), "wait for port");
            if (step == 0) {
                var min = VAT.offset(-1, -1, -2);
                var max = VAT.offset(1, 1, 0);
                for (var p : BlockPos.betweenClosed(min, max)) require(level.isEmptyBlock(p), "occupied " + p);
                for (var p : BlockPos.betweenClosed(min, max))
                    if (!p.equals(VAT.north()) && !p.equals(VAT))
                        level.setBlockAndUpdate(p, Blocks.NETHERITE_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(VAT, DestroyBlocks.VAT_CONTROLLER.getDefaultState()
                    .setValue(VatControllerBlock.FACING, Direction.SOUTH));
            }
            var vat = (VatControllerBlockEntity) Objects.requireNonNull(level.getBlockEntity(VAT));
            if (step == 0 && vat.getVatOptional().isEmpty()) vat.tryMakeVat();
            require(vat.getVatOptional().isPresent(), "vat");
            var gas = output(level, "crude_oil", 4, 1000);
            var acid = output(level, "borax", 0, 500);
            switch (stage) {
                case "build", "empty", "vessel" -> {
                    require(quantity(vat, PROPENE) == 0 && quantity(vat, ISOPROPANOL) == 0, "dirty vat");
                    if (!rawPath && !wetPath) checkProducts(source);
                }
                case "gas" -> {
                    var split = Objects.requireNonNull(SeparationRecipe.find(level, "column", gas));
                    var cuts = split.outputs();
                    require(cuts.stream().map(FluidStack::getAmount).toList().equals(List.of(431, 114, 363, 92)), "cuts");
                    var cut = cuts.get(1);
                    require(cut.is(ProcessFraction.FRACTION.fluid()) && Math.abs(amount(cut, PROPENE)
                        - amount(gas, PROPENE)) < .001, "propene cut");
                    var port = port(level);
                    int portSim = port.fill(cut.copy(), SIMULATE);
                    require(portSim == 0, "fraction now accepted");
                    int portActual = port.fill(cut.copy(), EXECUTE);
                    int vatSim = vat.addFluid(cut.copy(), SIMULATE);
                    int rawSim = vat.addFluid(gas.copy(), SIMULATE);
                    source.sendSystemMessage(Component.literal("POLY cut=" + BuiltInRegistries.FLUID.getKey(cut.getFluid())
                        + " mB=" + cut.getAmount() + " portSim=" + portSim
                        + " vatSim=" + vatSim + " rawSim=" + rawSim + " portActual=" + portActual));
                    require(portActual == 0 && vatSim == 0 && rawSim == 1000, "recheck fraction boundary");
                    fill(level, gas.copyWithAmount(250));
                }
                case "prime" -> {
                    require(amount(acid, WATER) > 0 && amount(acid, PROTON) > 0
                        && amount(acid, PROPENE) == 0, "borax feed");
                    fill(level, acid);
                    source.sendSystemMessage(Component.literal("POLY primed=500"));
                }
                case "inject" -> {
                    report(source, vat);
                    require(quantity(vat, WATER) > 0 && quantity(vat, PROTON) > 0, "empty aqueous phase");
                    for (var species : List.of(PROPENE, METHANE, ETHENE, BUTADIENE, ISOPROPANOL, ACETONE))
                        require(quantity(vat, species) == 0, "unexpected " + species.getFullID());
                    var input = gas.copyWithAmount(250);
                    for (var species : List.of(PROPENE, METHANE, ETHENE, BUTADIENE))
                        require(amount(input, species) > 0, "gas lacks " + species.getFullID());
                    double target = amount(input, PROPENE);
                    fill(level, input);
                    source.sendSystemMessage(Component.literal("POLY injected=250 propeneIn=" + target));
                }
                case "raw" -> {
                    require(amount(gas, CYCLOHEXENE) == 0, "side product already present");
                    fill(level, gas.copyWithAmount(250));
                }
                case "water", "balance" -> {
                    report(source, vat);
                    for (var species : List.of(PROPENE, METHANE, ETHENE, BUTADIENE)) {
                        double expected = amount(gas, species) / 4;
                        double actual = quantity(vat, species);
                        if (species == ETHENE || species == BUTADIENE) actual += quantity(vat, CYCLOHEXENE);
                        require(expected > 0 && Math.abs(actual - expected) < .001, species.getFullID());
                    }
                    require(quantity(vat, ISOPROPANOL) == 0, "alcohol before water");
                    require(amount(acid, WATER) > 0 && amount(acid, PROTON) > 0, "borax feed");
                    fill(level, acid);
                }
                case "read", "observe", "measure" -> {
                    report(source, vat);
                    double alcohol = quantity(vat, ISOPROPANOL);
                    require(alcohol > 0 && quantity(vat, PROPENE) < amount(gas, PROPENE) / 4, "no conversion");
                }
            }
            state.putInt("Step", step + 1);
            state.putLong("Tick", level.getGameTime());
            storage.set(id, state);
            source.sendSystemMessage(Component.literal("POLY " + stage + " tick=" + level.getGameTime() + " passed=1"));
            return 1;
        } catch (Exception | LinkageError error) {
            source.sendSystemMessage(Component.literal("POLY ASSERTFAIL " + stage + " " + error));
            error.printStackTrace();
            return 0;
        }
    }

    private static IFluidHandler port(ServerLevel level) {
        return Objects.requireNonNull(level.getCapability(Capabilities.FluidHandler.BLOCK, VAT.north(2), Direction.NORTH));
    }

    private static void fill(ServerLevel level, FluidStack feed) {
        var port = port(level);
        int n = feed.getAmount();
        require(port.fill(feed.copy(), SIMULATE) == n && port.fill(feed, EXECUTE) == n, "port rejected " + n);
    }

    private static FluidStack output(ServerLevel level, String name, int index, int size) {
        var recipe = (SeparationRecipe) level.getRecipeManager().byKey(DestroyExtras.rl("separation/" + name))
            .orElseThrow().value();
        var stack = recipe.outputs().get(index);
        require(recipe.machine().equals("column") && stack.getAmount() == size, name);
        for (var species : List.of(ISOPROPANOL, ACETONE, ACETONE_CYANOHYDRIN, HYDRAZINE, AIBN))
            require(amount(stack, species) == 0, "unexpected intermediate " + species.getFullID());
        return stack;
    }

    private static double amount(FluidStack stack, LegacySpecies species) {
        if (stack.isEmpty()) return 0;
        var tag = Objects.requireNonNull(stack.get(DestroyDataComponents.MIXTURE));
        return (double) LegacyMixture.readNBT(tag.copy()).getConcentrationOf(species) * stack.getAmount();
    }

    private static double quantity(VatControllerBlockEntity vat, LegacySpecies species) {
        return amount(vat.getLiquidTankContents(), species) + amount(vat.getGasTankContents(), species);
    }

    private static void report(CommandSourceStack source, VatControllerBlockEntity vat) {
        var report = new StringBuilder("POLY total");
        report.append(" destroy:cyclohexene=").append(quantity(vat, CYCLOHEXENE));
        for (var species : List.of(METHANE, ETHENE, PROPENE, BUTADIENE, WATER, PROTON, ISOPROPANOL, ACETONE, AIBN))
            report.append(' ').append(species.getFullID()).append('=').append(quantity(vat, species));
        source.sendSystemMessage(Component.literal(report.toString()));
        require(quantity(vat, AIBN) == 0, "unexpected AIBN");
    }

    // Диагностика сопоставления ID. Продукты генератора никогда не попадают в чан.
    private static void checkProducts(CommandSourceStack source) {
        var group = (CarbonylGroup) ACETONE.getFunctionalGroups().getFirst();
        var input = new GenericReactant<>(ACETONE, group);
        var needed = DestroyReactions.AIBN_SYNTHESIS.getReactants();
        require(needed.contains(ACETONE_CYANOHYDRIN), "unexpected initiator recipe");
        int direct = 0, novel = 0, restored = 0, missed = 0;
        String example = "-";
        for (int i = 0; i < 64; i++) {
            var products = CYANIDE_NUCLEOPHILIC_ADDITION.generateReaction(input).getProducts();
            require(products.size() == 1, "product count");
            var product = products.iterator().next();
            if (needed.contains(product)) {
                require(product == ACETONE_CYANOHYDRIN, "wrong named product");
                direct++;
            } else {
                require(product.isNovel(), "unexpected named product " + product.getFullID());
                novel++;
                example = product.getFullID();
                var parsed = LegacySpecies.getMolecule(example);
                if (needed.contains(parsed)) restored++;
                else missed++;
            }
        }
        source.sendSystemMessage(Component.literal("POLY ids expected=" + ACETONE_CYANOHYDRIN.getFullID()
            + " direct=" + direct + " novel=" + novel + " restored=" + restored
            + " missed=" + missed + " example=" + example));
    }
}
