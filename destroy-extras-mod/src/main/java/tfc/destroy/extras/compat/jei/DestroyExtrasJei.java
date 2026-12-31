package tfc.destroy.extras.compat.jei;

import com.simibubi.create.compat.jei.category.BasinCategory;
import com.simibubi.create.compat.jei.category.CreateRecipeCategory;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.registration.IExtraIngredientRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.air.AirCollector;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

@JeiPlugin
public final class DestroyExtrasJei implements IModPlugin {
    private CreateRecipeCategory<BasinRecipe> electrolysis;
    private CreateRecipeCategory<BasinRecipe> etching;
    private CreateRecipeCategory<MetallurgyRecipe> metallurgy;
    private SeparationCategory centrifuge;
    private SeparationCategory column;

    @Override
    public ResourceLocation getPluginUid() {
        return DestroyExtras.rl("jei");
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        electrolysis = new CreateRecipeCategory.Builder<>(BasinRecipe.class)
            .addTypedRecipes(ExtrasRecipeTypes.ELECTROLYSIS)
            .itemIcon(DestroyExtras.ELECTROLYZER_BLOCK.get())
            .catalyst(DestroyExtras.ELECTROLYZER_BLOCK::get)
            .emptyBackground(177, 103)
            .build(DestroyExtras.rl("electrolysis"), info -> new BasinCategory(info, false));
        etching = new CreateRecipeCategory.Builder<>(BasinRecipe.class)
            .addTypedRecipes(ExtrasRecipeTypes.ETCHING)
            .itemIcon(DestroyExtras.ETCHING_BATH_BLOCK.get())
            .catalyst(DestroyExtras.ETCHING_BATH_BLOCK::get)
            .emptyBackground(177, 103)
            .build(DestroyExtras.rl("etching"), info -> new BasinCategory(info, false));
        metallurgy = new CreateRecipeCategory.Builder<>(MetallurgyRecipe.class)
            .addTypedRecipes(ExtrasRecipeTypes.METALLURGY)
            .itemIcon(DestroyExtras.METALLURGY_BLOCK.get())
            .catalyst(DestroyExtras.METALLURGY_BLOCK::get)
            .emptyBackground(177, 57)
            .build(DestroyExtras.rl("metallurgy"), MetallurgyCategory::new);
        var gui = registration.getJeiHelpers().getGuiHelper();
        centrifuge = new SeparationCategory(gui, "centrifuge");
        column = new SeparationCategory(gui, "column");
        registration.addRecipeCategories(metallurgy, electrolysis, etching,
            new ChemicalProcessCategory(gui), centrifuge, column);
    }

    @Override
    public void registerExtraIngredients(IExtraIngredientRegistration registration) {
        registration.addExtraIngredients(NeoForgeTypes.FLUID_STACK, ChemicalProcessCategory.namedFluids());
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        if (electrolysis != null) electrolysis.registerRecipes(registration);
        if (etching != null) etching.registerRecipes(registration);
        if (metallurgy != null) metallurgy.registerRecipes(registration);
        if (centrifuge != null) centrifuge.registerRecipes(registration);
        if (column != null) column.registerRecipes(registration);
        registration.addRecipes(ChemicalProcessCategory.TYPE, ChemicalProcessCategory.recipes());
        registration.addIngredientInfo(AirCollector.ITEM.get(), Component.translatable("jei.destroy_extras.process.collector_info"));
        registration.addIngredientInfo(DestroyExtras.FLUID_INTERFACE_ITEM.get(),
            Component.translatable("jei.destroy_extras.process.analysis_info"));
        for (var fluid : ChemicalProcessCategory.namedFluids()) {
            var info = fluid.is(IdentifiedFluids.ETCHANT.get())
                ? Component.translatable("jei.destroy_extras.process.ferric")
                : tfc.destroy.extras.fluids.ProcessGas.detect(fluid) != null
                    ? Component.translatable("jei.destroy_extras.process.gas_info")
                    : Component.translatable("jei.destroy_extras.process.fraction_info");
            registration.addIngredientInfo(fluid, NeoForgeTypes.FLUID_STACK, info);
        }
        var assembly = Component.translatable("jei.destroy_extras.process.assembly");
        var ports = Component.translatable("jei.destroy_extras.process.ports");
        var modules = Component.translatable("jei.destroy_extras.process.modules");
        registration.addItemStackInfo(ChemicalProcessCategory.part("reactor_controller"), assembly, ports, modules,
            Component.translatable("jei.destroy_extras.process.ammonia"));
        registration.addItemStackInfo(ChemicalProcessCategory.part("uv_reactor_controller"), assembly, ports, modules,
            Component.translatable("jei.destroy_extras.process.cooler"));
        for (String id : new String[] {"reactor_heater", "reactor_cooler", "reactor_vacuum", "reactor_compressor"}) {
            registration.addItemStackInfo(ChemicalProcessCategory.part(id), modules);
        }
        registration.addIngredientInfo(
            new ItemStack(DestroyExtras.ETCHING_BATH_BLOCK.get()),
            VanillaTypes.ITEM_STACK,
            Component.translatable("jei.destroy_extras.etching_bath.absorption"));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registration.addRecipeCatalysts(ChemicalProcessCategory.TYPE,
            new ItemStack(AirCollector.ITEM.get()), new ItemStack(DestroyExtras.FLUID_INTERFACE_ITEM.get()),
            ChemicalProcessCategory.part("reactor_controller"), ChemicalProcessCategory.part("uv_reactor_controller"));
        if (electrolysis != null) electrolysis.registerCatalysts(registration);
        if (etching != null) etching.registerCatalysts(registration);
        if (metallurgy != null) metallurgy.registerCatalysts(registration);
        if (centrifuge != null) centrifuge.registerCatalysts(registration);
        if (column != null) column.registerCatalysts(registration);
    }
}
