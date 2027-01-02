package tfc.destroy.extras.compat.jei;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.air.AirCollector;
import tfc.destroy.extras.air.AirCollectorEntity;
import tfc.destroy.extras.fluids.FluidInterfaceBlockEntity;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.fluids.ProcessGas;
import tfc.destroy.extras.fluids.ProcessFraction;
import tfc.destroy.extras.separation.MixtureSeparation;
import tfc.destroy.extras.reactor.ReactorLogic;

/** Примеры партий для JEI. Состав хранится в компонентах самих жидкостей, как и в машине. */
final class ChemicalProcessCategory implements IRecipeCategory<ChemicalProcessCategory.Step> {
    static final RecipeType<Step> TYPE = new RecipeType<>(DestroyExtras.rl("chemical_process"), Step.class);
    record Step(String id, Component title, Component hint, ItemStack machine, ItemStack extra,
                RecipeIngredientRole role, List<FluidStack> inputs, List<FluidStack> outputs, Component power) {}

    private final IDrawable icon;

    ChemicalProcessCategory(IGuiHelper gui) {
        icon = gui.createDrawableItemLike(AirCollector.ITEM.get());
    }

    static ItemStack part(String path) {
        return new ItemStack(BuiltInRegistries.ITEM.get(DestroyExtras.rl(path)));
    }

    private static FluidStack sample(ProcessGas gas) {
        return switch (gas) {
            case NITROGEN, OXYGEN -> gas.fromAir(MixtureFluid.airMixture(293F));
            case HYDROGEN, CHLORINE, HYDROGEN_CHLORIDE -> {
                var mixture = new LegacyMixture().addMolecule(gas.molecule(), 1F).setTemperature(293F);
                yield IdentifiedFluids.identify(MixtureFluid.of(gas == ProcessGas.HYDROGEN_CHLORIDE ? 100 : 50, mixture));
            }
        };
    }

    // Состав после растворения двух порций железа и отвода H2 при 298 K.
    static FluidStack ferricSolution() {
        var water = DestroyMolecules.WATER;
        var solution = new LegacyMixture()
            .addMolecule(DestroyMolecules.IRON_III, 18F / 500)
            .addMolecule(DestroyMolecules.PROTON, 46F / 500)
            .addMolecule(DestroyMolecules.CHLORIDE, 100F / 500)
            .addMolecule(water, LegacyMixture.pure(water).getConcentrationOf(water) * 400F / 500)
            .setTemperature(298F);
        return MixtureFluid.of(500, solution);
    }

    private static FluidStack pure(ProcessFraction product) {
        return MixtureFluid.of(250, LegacyMixture.pure(product.molecule()).setTemperature(298.15F));
    }

    static List<FluidStack> namedFluids() {
        List<FluidStack> fluids = new ArrayList<>();
        for (var gas : ProcessGas.values()) fluids.add(sample(gas));
        fluids.add(IdentifiedFluids.identify(ferricSolution()));
        for (var entry : ProcessFraction.values()) if (entry.molecule() != null)
            fluids.add(IdentifiedFluids.identify(pure(entry)));
        fluids.add(IdentifiedFluids.fraction(MixtureSeparation.example()));
        return fluids;
    }

    private static Component rating(int voltage, int current, int ticks) {
        return Component.translatable("jei.destroy_extras.metallurgy.rating", voltage, current, ticks);
    }

    private static Step analysis(String id, FluidStack input, Component hint) {
        var output = IdentifiedFluids.identify(input);
        return new Step("analysis_" + id, output.getHoverName(), hint, new ItemStack(DestroyExtras.FLUID_INTERFACE_ITEM.get()),
            ItemStack.EMPTY, RecipeIngredientRole.CATALYST, List.of(input), List.of(output),
            rating((int) FluidInterfaceBlockEntity.VOLTAGE, (int) FluidInterfaceBlockEntity.CURRENT, FluidInterfaceBlockEntity.ANALYSIS_TICKS));
    }

    static List<Step> recipes() {
        List<Step> steps = new ArrayList<>();
        steps.add(new Step("air", Component.translatable("jei.destroy_extras.process.air"),
            Component.translatable("jei.destroy_extras.process.intake"), new ItemStack(AirCollector.ITEM.get()),
            ItemStack.EMPTY, RecipeIngredientRole.CATALYST, List.of(),
            List.of(sample(ProcessGas.NITROGEN), sample(ProcessGas.OXYGEN)),
            rating(AirCollectorEntity.VOLTAGE, AirCollectorEntity.CURRENT, AirCollectorEntity.CYCLE_TICKS)));
        for (var gas : ProcessGas.values()) {
            steps.add(analysis(gas.name().toLowerCase(Locale.ROOT), IdentifiedFluids.asMixture(sample(gas)),
                Component.translatable("jei.destroy_extras.process.pure", FluidInterfaceBlockEntity.MIN_BATCH, FluidInterfaceBlockEntity.CAPACITY)));
        }
        for (var entry : ProcessFraction.values()) {
            if (entry.molecule() == null) continue;
            var input = pure(entry);
            var id = entry.name().toLowerCase(Locale.ROOT);
            steps.add(new Step("analysis_" + id, Component.translatable("fluid.destroy_extras." + id),
                Component.translatable("jei.destroy_extras.process.single"),
                new ItemStack(DestroyExtras.FLUID_INTERFACE_ITEM.get()), ItemStack.EMPTY, RecipeIngredientRole.CATALYST,
                List.of(input), List.of(IdentifiedFluids.identify(input)),
                rating((int) FluidInterfaceBlockEntity.VOLTAGE, (int) FluidInterfaceBlockEntity.CURRENT, FluidInterfaceBlockEntity.ANALYSIS_TICKS)));
        }
        var hcl = sample(ProcessGas.HYDROGEN_CHLORIDE);
        var hydrogen = sample(ProcessGas.HYDROGEN);
        steps.add(new Step("uv", Component.translatable("jei.destroy_extras.process.uv"),
            Component.translatable("jei.destroy_extras.process.cooler"), part("uv_reactor_controller"),
            part("reactor_cooler"), RecipeIngredientRole.CATALYST, List.of(hydrogen, sample(ProcessGas.CHLORINE)),
            List.of(hcl), rating(ReactorLogic.VOLTAGE, ReactorLogic.CURRENT, ReactorLogic.TIME)));
        // Из тега c:dusts/iron в сборке доступна собственная пыль. Два других варианта скрыты в JEI.
        var solution = ferricSolution();
        steps.add(new Step("iron", Component.translatable("jei.destroy_extras.process.iron"),
            Component.translatable("jei.destroy_extras.process.separation"), part("reactor_controller"),
            part("iron_dust").copyWithCount(2), RecipeIngredientRole.INPUT, List.of(hcl, new FluidStack(Fluids.WATER, 400)),
            List.of(solution, hydrogen.copyWithAmount(27)), rating(ReactorLogic.VOLTAGE, ReactorLogic.CURRENT, ReactorLogic.TIME)));
        steps.add(analysis("etchant", solution, Component.translatable("jei.destroy_extras.process.ferric")));
        return steps;
    }

    @Override public RecipeType<Step> getRecipeType() { return TYPE; }
    @Override public Component getTitle() { return Component.translatable("jei.destroy_extras.process.title"); }
    @Override public IDrawable getIcon() { return icon; }
    @Override public int getWidth() { return 176; }
    @Override public int getHeight() { return 108; }
    @Override public ResourceLocation getRegistryName(Step step) { return DestroyExtras.rl("chemical_process/" + step.id()); }

    @Override public void setRecipe(IRecipeLayoutBuilder b, Step step, IFocusGroup focus) {
        slots(b, step.inputs(), RecipeIngredientRole.INPUT, 3);
        slots(b, step.outputs(), RecipeIngredientRole.OUTPUT, 157);
        b.addSlot(RecipeIngredientRole.CATALYST, 80, step.extra().isEmpty() ? 28 : 17)
            .setStandardSlotBackground().addItemStack(step.machine());
        if (!step.extra().isEmpty()) {
            b.addSlot(step.role(), 80, 39).setStandardSlotBackground().addItemStack(step.extra());
        }
    }

    private static int row(int size, int i) { return size == 1 ? 28 : 17 + 22 * i; }

    private static void slots(IRecipeLayoutBuilder b, List<FluidStack> fluids, RecipeIngredientRole role, int x) {
        for (int i = 0; i < fluids.size(); i++) {
            var stack = fluids.get(i);
            b.addSlot(role, x, row(fluids.size(), i)).setStandardSlotBackground()
                .setFluidRenderer(stack.getAmount(), false, 16, 16).addIngredient(NeoForgeTypes.FLUID_STACK, stack);
        }
    }

    @Override public void draw(Step step, IRecipeSlotsView slots, GuiGraphics g, double x, double y) {
        var font = Minecraft.getInstance().font;
        g.drawCenteredString(font, step.title(), 88, 2, 0xFFFFFF);
        if (step.inputs().isEmpty()) {
            // Окружающий воздух не подаётся по трубе, поэтому здесь нет слота входной жидкости.
            g.drawString(font, Blocks.AIR.getName(), 8, 26, 0x353535, false);
            g.drawString(font, Component.translatable("jei.destroy_extras.process.amount", 1000), 8, 38, 0x353535, false);
        }
        g.drawString(font, "→", 63, 32, 0x454545, false);
        g.drawString(font, "→", 103, 32, 0x454545, false);
        amounts(g, step.inputs(), false);
        amounts(g, step.outputs(), true);
        g.drawCenteredString(font, step.power(), 88, 60, 0xFFFFFF);
        g.drawWordWrap(font, step.hint(), 3, 73, 170, 0x353535);
    }

    private static void amounts(GuiGraphics g, List<FluidStack> fluids, boolean right) {
        var font = Minecraft.getInstance().font;
        for (int i = 0; i < fluids.size(); i++) {
            var label = Component.translatable("jei.destroy_extras.process.amount", fluids.get(i).getAmount());
            g.drawString(font, label, right ? 153 - font.width(label) : 23, row(fluids.size(), i) + 4, 0x353535, false);
        }
    }
}
