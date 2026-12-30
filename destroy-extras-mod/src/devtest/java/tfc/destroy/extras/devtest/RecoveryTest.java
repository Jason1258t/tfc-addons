package tfc.destroy.extras.devtest;

import static tfc.destroy.extras.devtest.ScrapCraftTest.require;
import static tfc.destroy.extras.devtest.ScrapCraftTest.stack;
import static net.minecraft.core.Direction.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.LegacyReaction;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.metallurgy.MetallurgicalProcessorBlockEntity;
import tfc.destroy.extras.metallurgy.MetallurgyStatus;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** B2. Parallel independent leaches. Only products extracted from ports reach the next stage. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class RecoveryTest {
    private static final int ORE = 5, PRECIOUS = 6, CU = 11, NI = 13;
    private final CommandSourceStack source;
    private final ServerLevel level;

    private RecoveryTest(CommandSourceStack source) {
        this.source = source;
        level = source.getLevel();
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industryrecovery").requires(s -> s.hasPermission(2));
        for (String step : List.of("build", "boards", "feed", "leaching", "transfer", "recovering", "collect"))
            root.then(Commands.literal(step).executes(c -> new RecoveryTest(c.getSource()).run(step)));
        event.getDispatcher().register(root);
    }

    private void log(String text) {
        source.sendSystemMessage(Component.literal("B2 " + text));
    }

    private int run(String step) {
        try {
            switch (step) {
                case "build" -> {
                    nickelSources();
                    for (int i = 0; i <= NI; i++) {
                        M13Test.install(level, pos(i));
                        machine(i).setAutomationEnabled(true);
                    }
                }
                case "boards" -> new ScrapCraftTest(level, this::log).boards();
                case "feed" -> feed();
                case "leaching" -> {
                    for (int i = 0; i < ORE; i++) running(i, "electronic_scrap_leaching", 240, 4);
                    running(ORE, "leach_garnierite", 240, 4);
                }
                case "transfer" -> transfer();
                case "recovering" -> {
                    for (int i = PRECIOUS; i < CU; i++) running(i, "precious_metals_recovery", 600, 8);
                    for (int i = CU; i < NI; i++) running(i, "electrowin_copper", 600, 8);
                    running(NI, "electrowin_nickel", 600, 8);
                }
                case "collect" -> collect();
                default -> throw new IllegalArgumentException(step);
            }
            log(step + " passed=1");
            return 1;
        } catch (Exception | AssertionError | LinkageError error) {
            error.printStackTrace();
            source.sendFailure(Component.literal("B2 ASSERTFAIL " + step + " " + error + " " + error.getStackTrace()[0]));
            return 0;
        }
    }

    private static BlockPos pos(int number) {
        return new BlockPos(5 + (number % 4) * 9, -49, 5 + (number / 4) * 8);
    }

    private MetallurgicalProcessorBlockEntity machine(int i) {
        return (MetallurgicalProcessorBlockEntity) level.getBlockEntity(pos(i));
    }

    private MetallurgyRecipe recipe(String name) {
        return (MetallurgyRecipe) level.getRecipeManager().byKey(DestroyExtras.rl("metallurgy/" + name)).orElseThrow().value();
    }

    private static LegacyMixture mixture(FluidStack fluid) {
        return LegacyMixture.readNBT(fluid.getOrDefault(DestroyDataComponents.MIXTURE, new CompoundTag()));
    }

    private void nickelSources() {
        var vat = LegacyReaction.REACTIONS.entrySet().stream().filter(e -> e.getValue().containsProduct(SULFIDE))
            .map(e -> e.getKey()).toList();
        var outputs = level.getRecipeManager().getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get()).stream()
            .filter(r -> r.value().getFluidResults().stream().anyMatch(f -> f.has(DestroyDataComponents.MIXTURE)
                && mixture(f).getConcentrationOf(SULFIDE) > 0)).map(r -> r.id()).toList();
        log("vat=" + LegacyReaction.REACTIONS.size() + " sulfide=" + vat + " M13=" + outputs);
        require(!LegacyReaction.REACTIONS.isEmpty() && vat.isEmpty()
            && outputs.equals(List.of(DestroyExtras.rl("metallurgy/dissolve_nickel_sulfide"))), "new source");
        var first = recipe("precipitate_nickel");
        var second = recipe("dissolve_nickel_sulfide");
        var item = first.getRollableResults().getFirst().getStack();
        var returned = second.getFluidResults().get(1);
        require(item.is(DestroyExtras.NICKEL_SULFIDE.get()) && second.getIngredients().getFirst().test(item)
            && returned.getAmount() == 50 && first.getFluidIngredients().get(1).amount() == 50
            && first.getFluidIngredients().get(1).test(returned)
            && !first.getFluidIngredients().get(1).test(sulfuric())
            && second.getFluidIngredients().getFirst().test(sulfuric())
            && second.getFluidIngredients().getFirst().amount() == 250
            && first.getFluidResults().getFirst().getAmount() == 200
            && FluidStack.matches(second.getFluidResults().getFirst(), recipe("leach_garnierite").getFluidResults().getFirst()),
            "storage loop");
        log("loaded storage Ni=250->250 reagent=50->50 acid=250->200 sulfateRejected=true");
    }

    private static FluidStack sulfuric() {
        return MixtureFluid.of(250, new LegacyMixture().addMolecule(PROTON, 2).addMolecule(SULFATE, 1).addMolecule(WATER, 10));
    }

    private void load(int i, FluidStack fluid, ItemStack... items) {
        var port = level.getCapability(Capabilities.ItemHandler.BLOCK, pos(i), WEST);
        for (int slot = 0; slot < items.length; slot++)
            require(port.insertItem(slot, items[slot], false).isEmpty(), "item " + i);
        int amount = fluid.getAmount();
        require(level.getCapability(Capabilities.FluidHandler.BLOCK, pos(i), WEST).fill(fluid, EXECUTE) == amount,
            "fill " + i);
        M13Test.power(level, pos(i).east(2), i <= ORE ? 240 : 600);
    }

    private void feed() throws ReflectiveOperationException {
        var scrap = new ScrapCraftTest(level, this::log).components();
        for (int i = 0; i < ORE; i++) load(i, sulfuric(), scrap.get(i));
        load(ORE, sulfuric(), stack("tfc:powder/garnierite", 1));
    }

    private void running(int i, String id, int volts, int amps) {
        var p = machine(i);
        var label = i + " " + p.recipeId() + " " + p.status() + " progress=" + p.progress
            + " V=" + p.device().measuredVoltage() + " A=" + p.device().measuredCurrent();
        require(p.status() == MetallurgyStatus.RUNNING && DestroyExtras.rl("metallurgy/" + id).equals(p.recipeId())
            && p.progress > 0 && p.batches == 0 && Math.abs(p.device().measuredVoltage() - volts) < 1
            && Math.abs(p.device().measuredCurrent() - amps) < 0.2, label);
        log(label);
    }

    private ItemStack extract(int i, String id) {
        var result = level.getCapability(Capabilities.ItemHandler.BLOCK, pos(i), EAST).extractItem(3, 64, false);
        require(result.is(stack("destroy_extras:" + id, 1).getItem()) && result.getCount() == 1, "extract " + i);
        return result;
    }

    private FluidStack drain(int i, Direction side, String id, int amount) {
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK, pos(i), side);
        var fluid = port.drain(8000, EXECUTE);
        require(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString().equals(id)
            && fluid.getAmount() == amount && port.drain(1, EXECUTE).isEmpty(), i + " " + side + " " + fluid);
        return fluid;
    }

    private void finished(int i) {
        var p = machine(i);
        require(p.batches == 1 && p.progress == 0 && p.input.isEmpty() && p.reagent.isEmpty()
            && p.output.isEmpty() && p.secondaryOutput.isEmpty(), "fluid balance " + i);
        for (int slot = 0; slot < 5; slot++) require(p.items.getStackInSlot(slot).isEmpty(), "item balance " + i);
    }

    private void transfer() {
        var copper = new FluidTank(500);
        for (int i = 0; i < ORE; i++) {
            var residue = extract(i, "precious_residue");
            var fluid = drain(i, EAST, "destroy:mixture", 100);
            require(mixture(fluid).getConcentrationOf(COPPER_II) == 2 && copper.fill(fluid, EXECUTE) == 100, "Cu solution");
            finished(i);
            var acid = MixtureFluid.of(250, new LegacyMixture().addMolecule(PROTON, 4).addMolecule(CHLORIDE, 3)
                .addMolecule(NITRATE, 1).addMolecule(WATER, 10));
            load(PRECIOUS + i, acid, residue, stack("tfc:powder/lime", 1));
        }
        for (int i = CU; i < NI; i++) load(i, copper.drain(250, EXECUTE));
        require(copper.isEmpty(), "Cu carry");
        extract(ORE, "gangue");
        var nickel = drain(ORE, EAST, "destroy:mixture", 250);
        require(mixture(nickel).getConcentrationOf(NICKEL_ION) == 2, "Ni solution");
        finished(ORE);
        load(NI, nickel);
        log("scrap=5 sulfate=1250 CuSolution=500->2x250 residue=5 lime=5 nitrate=1250 NiSolution=250 gangue=1");
    }

    private void collect() {
        var craft = new ScrapCraftTest(level, this::log);
        var gold = new FluidTank(100);
        var silver = new FluidTank(100);
        var copper = new FluidTank(100);
        var acid = new FluidTank(400);
        int bricks = 0;
        for (int i = PRECIOUS; i < CU; i++) {
            require(gold.fill(drain(i, EAST, "tfc:metal/gold", 1), EXECUTE) == 1, "Au");
            require(silver.fill(drain(i, SOUTH, "tfc:metal/silver", 2), EXECUTE) == 2, "Ag");
            bricks += craft.brick(extract(i, "stabilized_tailings")).getCount();
            finished(i);
        }
        for (int i = CU; i < NI; i++) {
            require(copper.fill(drain(i, EAST, "tfc:metal/copper", 5), EXECUTE) == 5, "Cu");
            require(acid.fill(drain(i, SOUTH, "destroy:mixture", 200), EXECUTE) == 200, "acid");
            finished(i);
        }
        require(bricks == 5 && recipe("electronic_scrap_leaching").getFluidIngredients().getFirst().test(acid.getFluid()),
            "brick or acid");
        log("scrap eastCu=" + copper.getFluidAmount() + " southAcid=" + acid.getFluidAmount()
            + " eastAu=" + gold.getFluidAmount() + " southAg=" + silver.getFluidAmount()
            + " mortar=5 bricks=" + bricks + " remains=0");
        var ni = drain(NI, EAST, "tfc:metal/nickel", 5);
        var ret = drain(NI, SOUTH, "destroy:mixture", 200);
        finished(NI);
        log("garnierite=1 sulfate=250 sulfideIn=0 eastNi=" + ni.getAmount() + " southAcid=" + ret.getAmount());
    }
}
