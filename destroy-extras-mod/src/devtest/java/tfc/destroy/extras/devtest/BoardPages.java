package tfc.destroy.extras.devtest;

import static petrolpark.mc.destroy.chemistry.legacy.index.DestroyMolecules.*;

import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.VanillaEmiRecipeCategories;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.jemi.JemiRecipe;
import ee.extras.pcb.PcbItems;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.common.Internal;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.chemistry.legacy.LegacyMixture;
import petrolpark.mc.destroy.chemistry.legacy.LegacySpecies;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.recipe.EtchingRecipe;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;
import tfc.stand.scene.Scene;

/** Сопоставление синхронизированных рецептов с тем, что действительно показывает JEI. */
final class BoardPages {
    private BoardPages() {}

    static Set<ResourceLocation> metallurgyIds() {
        var ids = Minecraft.getInstance().getConnection().getRecipeManager()
            .getAllRecipesFor(ExtrasRecipeTypes.METALLURGY_TYPE.get()).stream()
            .map(RecipeHolder::id).collect(Collectors.toSet());
        boolean bayer = ModList.get().isLoaded("tfc_ie_addon");
        if (ids.size() != (bayer ? 29 : 24) || ids.contains(DestroyExtras.rl("metallurgy/bayer_digest")) != bayer
                || !ids.contains(DestroyExtras.rl("industry/polymer_start"))
                || !ids.contains(DestroyExtras.rl("metallurgy/regenerate_etchant"))
                || !ids.contains(DestroyExtras.rl("metallurgy/regenerate_etchant_l1"))) {
            throw new IllegalStateException("Набор металлургии " + ids);
        }
        return ids;
    }

    static void mask(Scene scene) {
        var mc = Minecraft.getInstance();
        var recipes = mc.getConnection().getRecipeManager();
        var input = CraftingInput.of(2, 1, List.of(new ItemStack(Items.PAPER), new ItemStack(Items.BLACK_DYE)));
        var holder = recipes.getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, input, mc.level)
            .orElseThrow();
        var mask = holder.value().assemble(input, mc.level.registryAccess());
        var topology = mask.get(PcbItems.PCB_TOPOLOGY.get());
        var bath = (EtchingRecipe) recipes.byKey(DestroyExtras.rl("etching/l1_board")).orElseThrow().value();
        var board = bath.result(mask);
        scene.check("L1 бумага и краситель " + holder.id() + " " + topology,
            holder.id().equals(ResourceLocation.parse("ee_extras:l1_mask")) && mask.getCount() == 1
            && mask.is(PcbItems.L1_MASK.get()) && topology != null && topology.getInt("level") == 1
            && "hand_drawn".equals(topology.getString("template"))
            && bath.validItems(new ItemStack(PcbItems.L1_BOARD_BLANK.get()), mask)
            && !bath.validMask(new ItemStack(PcbItems.L1_MASK.get()))
            && board.is(PcbItems.L1_BOARD.get()) && topology.equals(board.get(PcbItems.PCB_TOPOLOGY.get())));

        // EMI обслуживает обычный верстак сам. В JEI категория может не содержать этой страницы.
        var jei = Internal.getJeiRuntime().getRecipeManager();
        var count = jei.createRecipeLookup(RecipeTypes.CRAFTING).get().filter(p -> p.id().equals(holder.id())).count();
        scene.note("JEI crafting " + holder.id() + " count=" + count);
        var candidates = EmiApi.getRecipeManager().getRecipes().stream()
            .filter(p -> holder.id().equals(p.getId()) || fromJei(p, holder.id())).toList();
        for (var p : candidates) {
            scene.note("EMI mask class=" + p.getClass().getName() + " category=" + p.getCategory().getId()
                + " id=" + p.getId() + " original=" + (p instanceof JemiRecipe<?> j ? j.originalId : p.getId())
                + " holder=" + (p instanceof JemiRecipe<?> j && j.recipe instanceof RecipeHolder<?> h ? h.id() : "-")
                + " inputs=" + p.getInputs().stream()
                    .map(i -> i.getEmiStacks().stream().map(BoardPages::describe).toList()).toList()
                + " outputs=" + p.getOutputs().stream().map(BoardPages::describe).toList());
        }
        // У JEMI исходный ID может совпадать с верстаком у другой машины.
        var crafting = candidates.stream().filter(p -> !(p instanceof JemiRecipe<?>)
            && p.getCategory() == VanillaEmiRecipeCategories.CRAFTING && holder.id().equals(p.getId())).toList();
        var page = unique(crafting, "EMI crafting " + holder.id());
        boolean matches = matchesCraft(page, input, mask);
        scene.check("EMI рецепт ручной маски совпадает с верстаком " + page.getId(), matches);
        if (!matches) return;
        EmiApi.displayRecipe(page);
    }

    private static String describe(EmiStack stack) {
        return stack.getAmount() + "x" + stack.getId() + stack.getComponentChanges();
    }

    private static boolean matchesCraft(EmiRecipe page, CraftingInput input, ItemStack mask) {
        var slots = page.getInputs();
        var outputs = page.getOutputs();
        if (slots.size() != 2 || slots.stream().anyMatch(i -> i.getAmount() != 1 || i.getEmiStacks().size() != 1)
                || outputs.size() != 1 || !ItemStack.matches(mask, outputs.getFirst().getItemStack())) return false;
        var a = slots.get(0).getEmiStacks().getFirst().getItemStack();
        var b = slots.get(1).getEmiStacks().getFirst().getItemStack();
        return ItemStack.matches(input.getItem(0), a) && ItemStack.matches(input.getItem(1), b)
            || ItemStack.matches(input.getItem(0), b) && ItemStack.matches(input.getItem(1), a);
    }

    private static boolean fromJei(EmiRecipe page, ResourceLocation id) {
        return page instanceof JemiRecipe<?> jemi
            && (id.equals(jemi.originalId) || jemi.recipe instanceof RecipeHolder<?> h && id.equals(h.id()));
    }

    private static EmiRecipe unique(List<EmiRecipe> pages, String label) {
        if (pages.size() != 1) throw new IllegalStateException(label + " count=" + pages.size());
        return pages.getFirst();
    }

    static void showReturn(Scene scene) {
        var id = DestroyExtras.rl("metallurgy/regenerate_etchant_l1");
        var page = unique(EmiApi.getRecipeManager().getRecipes().stream()
            .filter(p -> fromJei(p, id) && ExtrasRecipeTypes.METALLURGY_ID.equals(p.getCategory().getId()))
            .toList(), "JEMI " + id);
        scene.check("EMI страница " + id + " " + page.getId(),
            ExtrasRecipeTypes.METALLURGY_ID.equals(page.getCategory().getId()));
        EmiApi.displayRecipe(page);
    }

    static void regeneration(Scene scene) {
        var manager = Internal.getJeiRuntime().getRecipeManager();
        regeneration(scene, manager.getRecipeType(ExtrasRecipeTypes.METALLURGY_ID).orElseThrow());
    }

    private static <T> void regeneration(Scene scene, RecipeType<T> type) {
        var jei = Internal.getJeiRuntime();
        var manager = jei.getRecipeManager();
        var category = manager.getRecipeCategory(type);
        var pages = manager.createRecipeLookup(type).get().collect(Collectors.toMap(
            page -> page instanceof RecipeHolder<?> h ? h.id() : category.getRegistryName(page), page -> page));
        var ids = metallurgyIds();
        scene.check("JEI металлургия " + pages.size() + "/" + ids.size(), pages.keySet().equals(ids));
        var starter = manager.getRecipeIngredients(category, pages.get(DestroyExtras.rl("industry/polymer_start")));
        var split = starter.getIngredients(RecipeIngredientRole.OUTPUT).stream()
            .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow()).toList();
        scene.check("JEI старт полимера, два раздельных выхода", split.size() == 2
            && Math.abs(amount(volume(split, 250), AIBN) - 1) < .001
            && Math.abs(amount(volume(split, 100), ETHENE) - 10) < .001);
        var page = pages.get(DestroyExtras.rl("metallurgy/regenerate_etchant_l1"));
        var slots = manager.getRecipeIngredients(category, page);
        var in = slots.getIngredients(RecipeIngredientRole.INPUT).stream()
            .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow()).toList();
        var out = slots.getIngredients(RecipeIngredientRole.OUTPUT).stream()
            .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow()).toList();
        var feed = volume(in, 250);
        var gas = volume(in, 3);
        var main = volume(out, 200);
        var copper = volume(out, 50);
        scene.check("JEI L1 250+3 → 200+50, железо 9, медь 3", in.size() == 2 && out.size() == 2
            && inventory(feed, 3, 6, 3) && Math.abs(amount(gas, CHLORINE) - 3) < .001
            && inventory(main, 9, 0, 0) && inventory(copper, 0, 0, 3)
            && Math.abs(amount(feed, CHLORIDE) + 6 - amount(main, CHLORIDE) - amount(copper, CHLORIDE)) < .001
            && Math.abs(amount(feed, WATER) - amount(main, WATER) - amount(copper, WATER)) < .005);
        showReturn(scene);
    }

    private static FluidStack volume(List<FluidStack> fluids, int amount) {
        return fluids.stream().filter(f -> f.getAmount() == amount).findFirst()
            .orElseThrow(() -> new IllegalStateException("Нет " + amount + " мБ в " + fluids));
    }

    private static boolean inventory(FluidStack fluid, int ferric, int ferrous, int copper) {
        return Math.abs(amount(fluid, IRON_III) - ferric) < .001
            && Math.abs(amount(fluid, IRON_II) - ferrous) < .001
            && Math.abs(amount(fluid, COPPER_II) - copper) < .001;
    }

    private static double amount(FluidStack stack, LegacySpecies species) {
        var mixture = LegacyMixture.readNBT(stack.get(DestroyDataComponents.MIXTURE).copy(), false);
        return mixture.getConcentrationOf(species) * stack.getAmount();
    }
}
