package tfc.destroy.extras.compat.jei;

import com.simibubi.create.compat.jei.category.BasinCategory;
import com.simibubi.create.compat.jei.category.CreateRecipeCategory;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

@JeiPlugin
public final class DestroyExtrasJei implements IModPlugin {
    private CreateRecipeCategory<BasinRecipe> electrolysis;
    private CreateRecipeCategory<BasinRecipe> etching;
    private CreateRecipeCategory<MetallurgyRecipe> metallurgy;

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
        registration.addRecipeCategories(metallurgy, electrolysis, etching);
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        if (electrolysis != null) electrolysis.registerRecipes(registration);
        if (etching != null) etching.registerRecipes(registration);
        if (metallurgy != null) metallurgy.registerRecipes(registration);
        registration.addIngredientInfo(
            new ItemStack(DestroyExtras.ETCHING_BATH_BLOCK.get()),
            VanillaTypes.ITEM_STACK,
            Component.translatable("jei.destroy_extras.etching_bath.absorption"));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        if (electrolysis != null) electrolysis.registerCatalysts(registration);
        if (etching != null) etching.registerCatalysts(registration);
        if (metallurgy != null) metallurgy.registerCatalysts(registration);
    }
}
