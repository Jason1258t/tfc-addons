package tfc.destroy.extras.compat.jei;

import com.simibubi.create.compat.jei.category.CreateRecipeCategory;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import tfc.destroy.extras.recipe.MetallurgyRecipe;

/** Слева входы, справа выходы. Верхний ряд предметный, нижний — жидкостный. */
final class MetallurgyCategory extends CreateRecipeCategory<MetallurgyRecipe> {
    MetallurgyCategory(Info<MetallurgyRecipe> info) { super(info); }

    @Override protected void setRecipe(IRecipeLayoutBuilder b, MetallurgyRecipe r, IFocusGroup focus) {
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
        if (r.catalystItem() != null)
            g.drawCenteredString(font, Component.translatable("jei.destroy_extras.metallurgy.keep"), 88, 37, 0xFFFFFF);
        g.drawString(font, "→", 52, 25, 0x454545, false);
        g.drawString(font, "→", 115, 25, 0x454545, false);
    }
}
