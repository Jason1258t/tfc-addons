package tfc.destroy.extras.compat.jei;

import java.util.ArrayList;
import java.util.Comparator;
import tfc.destroy.extras.separation.MixtureSeparation;
import java.util.List;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.fluids.FluidStack;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Схема отводов. Состав и объём каждой фракции приходят в рецепте с сервера. */
final class SeparationCategory implements IRecipeCategory<SeparationCategory.Page> {
    record Page(ResourceLocation id, List<FluidStack> feeds, int amount, List<FluidStack> products,
                int duration, List<Component> places) {
        Page(RecipeHolder<SeparationRecipe> holder) {
            this(holder.id(), holder.value().inputs(), holder.value().inputAmount(),
                holder.value().outputs(), holder.value().duration(), places(holder.value()));
        }

        private static List<Component> places(SeparationRecipe recipe) {
            var names = new ArrayList<Component>();
            for (var tag : recipe.biomeTags()) {
                var id = tag.location();
                names.add(Component.translatableWithFallback(id.toLanguageKey("jei.destroy_extras.biome_tag"), "#" + id));
            }
            for (var id : recipe.biomes())
                names.add(Component.translatableWithFallback(id.toLanguageKey("biome"), id.toString()));
            return List.copyOf(names);
        }
    }

    // Кольца выходов снизу вверх, как на модели колонны.
    private static final int[] RINGS = {0xFFDEAE24, 0xFFE36F29, 0xFFC44134, 0xFF346AA4, 0xFF398657};
    private final String machine;
    private final boolean column;
    private final RecipeType<Page> type;
    private final ItemStack controller;
    private final IDrawable icon;

    SeparationCategory(IGuiHelper gui, String machine) {
        this.machine = machine;
        this.column = machine.equals("column");
        this.type = new RecipeType<>(DestroyExtras.rl(machine), Page.class);
        this.controller = ChemicalProcessCategory.part(column ? "column_controller" : "centrifuge");
        this.icon = gui.createDrawableItemStack(controller);
    }

    void registerRecipes(IRecipeRegistration registration) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            var pages = connection.getRecipeManager().getAllRecipesFor(SeparationRecipe.type()).stream()
                .filter(holder -> machine.equals(holder.value().machine()))
                .sorted(Comparator.<RecipeHolder<SeparationRecipe>>comparingInt(h ->
                    h.id().getPath().equals("separation/crude_oil") ? 0 : 1).thenComparing(RecipeHolder::id))
                .map(Page::new).filter(page -> !page.feeds().isEmpty()).toList();
            var examples = new ArrayList<>(pages);
            var demo = SeparationRecipe.find(Minecraft.getInstance().level, machine, MixtureSeparation.example());
            if (demo != null) examples.add(new Page(DestroyExtras.rl("separation/example_" + machine),
                demo.inputs(), demo.inputAmount(), demo.outputs(), demo.duration(), Page.places(demo)));
            registration.addRecipes(type, examples);
        }
        registration.addItemStackInfo(controller, column
            ? Component.translatable("jei.destroy_extras.separation.column_info")
            : Component.translatable("jei.destroy_extras.separation.centrifuge_info"));
    }

    void registerCatalysts(IRecipeCatalystRegistration registration) {
        registration.addRecipeCatalysts(type, controller);
    }

    @Override public RecipeType<Page> getRecipeType() { return type; }
    @Override public Component getTitle() { return column
        ? Component.translatable("jei.destroy_extras.separation.tower")
        : Component.translatable("jei.destroy_extras.separation.spin"); }
    @Override public IDrawable getIcon() { return icon; }
    @Override public int getWidth() { return 176; }
    @Override public int getHeight() { return column ? 94 : 84; }
    @Override public ResourceLocation getRegistryName(Page page) { return page.id(); }

    // Индекс в рецепте идёт снизу вверх у колонны, от бокового порта к нижнему у центрифуги.
    private int row(Page page, int index) {
        return column ? center() - 8 + ((page.products().size() - 1) * 18) / 2 - index * 18 : 22 + index * 24;
    }
    private int center() { return column ? 47 : 42; }

    private Component port(int index) {
        if (column) return Component.translatable("jei.destroy_extras.separation.stage", index + 1);
        return index == 0 ? Component.translatable("jei.destroy_extras.separation.side")
            : Component.translatable("jei.destroy_extras.separation.bottom");
    }

    private Component inlet() {
        return column ? Component.translatable("jei.destroy_extras.separation.front")
            : Component.translatable("jei.destroy_extras.separation.top");
    }

    @Override public void setRecipe(IRecipeLayoutBuilder builder, Page page, IFocusGroup focus) {
        builder.addInputSlot(16, center() - 8).setStandardSlotBackground()
            .setFluidRenderer(page.amount(), false, 16, 16)
            .addIngredients(NeoForgeTypes.FLUID_STACK, page.feeds())
            .addRichTooltipCallback((slot, tip) -> {
                tip.add(inlet());
                for (var biome : page.places()) {
                    tip.add(Component.translatable("jei.destroy_extras.separation.biome").append(" · ")
                        .append(biome));
                }
            });
        builder.addSlot(RecipeIngredientRole.CATALYST, 54, center() - 8).setStandardSlotBackground()
            .addItemStack(controller);
        for (int i = 0; i < page.products().size(); i++) {
            var output = page.products().get(i);
            var label = port(i);
            builder.addOutputSlot(156, row(page, i)).setStandardSlotBackground()
                .setFluidRenderer(output.getAmount(), false, 16, 16)
                .addIngredient(NeoForgeTypes.FLUID_STACK, output)
                .addRichTooltipCallback((slot, tip) -> tip.add(label));
        }
    }

    private static Component amount(int mb) {
        return Component.translatable("jei.destroy_extras.process.amount", mb);
    }

    @Override public void draw(Page page, IRecipeSlotsView slots, GuiGraphics g, double mouseX, double mouseY) {
        var font = Minecraft.getInstance().font;
        var power = column ? Component.translatable("jei.destroy_extras.separation.heat", page.duration())
            : Component.translatable("jei.destroy_extras.separation.drive", page.duration());
        g.drawCenteredString(font, power, column ? 42 : 88, 2, 0xFFFFFF);
        if (page.id().getPath().startsWith("separation/example_"))
            g.drawCenteredString(font, Component.translatable("jei.destroy_extras.separation.example"),
                42, center() - 31, 0xFFE783);
        if (!page.places().isEmpty()) {
            g.drawCenteredString(font, Component.translatable("jei.destroy_extras.separation.biome"),
                24, center() - 32, 0xFFE783);
        }
        g.drawCenteredString(font, inlet(), 24, center() - 20, 0xFFFFFF);
        g.drawCenteredString(font, amount(page.amount()), 24, center() + 12, 0xFFFFFF);
        g.drawString(font, "→", 38, center() - 4, 0x353535, false);
        int pipe = 0xFF485552;
        int last = page.products().size() - 1;
        g.fill(72, center() - 1, 84, center() + 1, pipe);
        g.fill(82, Math.min(row(page, 0), row(page, last)) + 7, 84, Math.max(row(page, 0), row(page, last)) + 9, pipe);
        for (int i = 0; i <= last; i++) {
            int y = row(page, i);
            g.fill(84, y + 7, 93, y + 9, pipe);
            if (column) g.fill(87, y + 5, 91, y + 11, RINGS[i]);
            g.drawString(font, port(i), 96, y, 0x353535, false);
            g.drawString(font, amount(page.products().get(i).getAmount()), 96, y + 9, 0x353535, false);
        }
        g.drawCenteredString(font, Component.translatable("jei.destroy_extras.separation.tanks"),
            column ? 42 : 88, getHeight() - 11, 0xFFFFFF);
    }
}
