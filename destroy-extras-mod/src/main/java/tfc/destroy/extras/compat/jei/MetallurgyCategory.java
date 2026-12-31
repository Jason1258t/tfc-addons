package tfc.destroy.extras.compat.jei;

import com.simibubi.create.compat.jei.category.CreateRecipeCategory;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import tfc.destroy.extras.recipe.MetallurgyRecipe;
import tfc.destroy.extras.metallurgy.EtchantRegeneration;
import tfc.destroy.extras.etching.EtchingChemistry;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.minecraft.MixtureFluid;
import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

/** Слева входы, справа выходы. Верхний ряд предметный, нижний — жидкостный. */
final class MetallurgyCategory extends CreateRecipeCategory<MetallurgyRecipe> {
    MetallurgyCategory(Info<MetallurgyRecipe> info) { super(info); }

    @Override protected void setRecipe(IRecipeLayoutBuilder b, MetallurgyRecipe r, IFocusGroup focus) {
        if (r.regeneration()) {
            int dose = r.getFluidIngredients().get(1).amount();
            var gas = MixtureFluid.of(dose, new LegacyMixture().addMolecule(CHLORINE, 1));
            var feed = dose == 3 ? EtchingChemistry.spentEtchant(ChemicalProcessCategory.ferricSolution(), 250, 3)
                : MixtureFluid.of(250, new LegacyMixture().addMolecule(IRON_II, 6).addMolecule(COPPER_II, 3)
                    .addMolecule(CHLORIDE, 18).addMolecule(WATER, 20));
            b.addInputSlot(5, 36).setBackground(getRenderedSlot(), -1, -1)
                .setFluidRenderer(250, false, 16, 16).addIngredient(NeoForgeTypes.FLUID_STACK, feed);
            b.addInputSlot(24, 36).setBackground(getRenderedSlot(), -1, -1)
                .setFluidRenderer(dose, false, 16, 16).addIngredient(NeoForgeTypes.FLUID_STACK, gas);
            var products = EtchantRegeneration.plan(r, feed, gas);
            for (int i = 0; i < products.size(); i++) addFluidSlot(b, 137 + 19*i, 36, products.get(i));
            return;
        }
        for (int i = 0; i < r.getIngredients().size(); i++)
            b.addInputSlot(5 + i * 19, 17).setBackground(getRenderedSlot(), -1, -1).addIngredients(r.getIngredients().get(i));
        for (int i = 0; i < r.getFluidIngredients().size(); i++)
            addFluidSlot(b, 5 + i * 19, 36, r.getFluidIngredients().get(i));
        for (int i = 0; i < r.getRollableResults().size(); i++)
            b.addOutputSlot(137 + i * 19, 17).setBackground(getRenderedSlot(), -1, -1)
                .addItemStack(r.getRollableResults().get(i).getStack());
        for (int i = 0; i < r.getFluidResults().size(); i++)
            addFluidSlot(b, 137 + i * 19, 36, r.getFluidResults().get(i));
        if (r.catalystItem() != null)
            b.addSlot(RecipeIngredientRole.CATALYST, 80, 17).setBackground(getRenderedSlot(), -1, -1)
                .addItemStack(new ItemStack(r.catalystItem()));
    }

    @Override protected void draw(MetallurgyRecipe r, IRecipeSlotsView slots, GuiGraphics g, double x, double y) {
        var font = Minecraft.getInstance().font;
        g.drawCenteredString(font, Component.translatable("jei.destroy_extras.metallurgy.rating",
            r.voltage(), r.current(), r.getProcessingDuration()), 88, 3, 0xFFFFFF);
        if (r.regeneration()) {
            g.drawCenteredString(font, Component.translatable("jei.destroy_extras.metallurgy.dynamic"), 88, 16, 0xFFFFFF);
            if (r.getFluidIngredients().get(1).amount() == 3)
                g.drawCenteredString(font, Component.translatable("jei.destroy_extras.metallurgy.makeup"), 88, 26, 0xFFFFFF);
        }
        if (r.catalystItem() != null)
            g.drawCenteredString(font, Component.translatable("jei.destroy_extras.metallurgy.keep"), 88, 37, 0xFFFFFF);
        int arrowY = r.regeneration() ? 36 + (16 - font.lineHeight) / 2 : 25;
        g.drawString(font, "→", 52, arrowY, 0x454545, false);
        g.drawString(font, "→", 115, arrowY, 0x454545, false);
    }
}
