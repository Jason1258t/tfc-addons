package tfc.destroy.extras.devtest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import mezz.jei.api.neoforge.NeoForgeTypes;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.common.Internal;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.fluids.FluidStack;
import petrolpark.mc.destroy.DestroyDataComponents;
import petrolpark.mc.destroy.DestroyFluids;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.fluids.IdentifiedFluids;
import tfc.stand.scene.Scene;

/** Read the registered JEI pages and their actual slots, independent of the recipe builder. */
final class ProcessPages {
    private ProcessPages() {}

    static void check(Scene scene) {
        var manager = Internal.getJeiRuntime().getRecipeManager();
        verify(scene, manager.getRecipeType(DestroyExtras.rl("chemical_process")).orElseThrow());
    }

    private static <T> void verify(Scene scene, RecipeType<T> type) {
        var manager = Internal.getJeiRuntime().getRecipeManager();
        var category = manager.getRecipeCategory(type);
        var pages = manager.createRecipeLookup(type).get()
            .collect(Collectors.toMap(category::getRegistryName, page -> page));
        Map<String, Integer> samples = new LinkedHashMap<>();
        samples.put("nitrogen", 781);
        samples.put("oxygen", 219);
        samples.put("hydrogen", 50);
        samples.put("chlorine", 50);
        samples.put("hydrogen_chloride", 100);
        samples.put("etchant", 500);
        for (String id : List.of("process_water", "ethanol", "methanol", "acetone", "benzene", "toluene",
                "isopropanol", "glycerol", "acetic_acid", "chloroform")) samples.put(id, 250);
        for (var sample : samples.entrySet()) {
            String name = sample.getKey();
            var id = DestroyExtras.rl(name.equals("etchant") ? "etching_solution" : name);
            var page = pages.get(pageId("analysis_" + name));
            scene.check("JEI анализ " + id, page != null);
            if (page == null) continue;
            var slots = manager.getRecipeIngredients(category, page);
            var inputs = slots.getIngredients(RecipeIngredientRole.INPUT).stream()
                .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow()).toList();
            var outputs = slots.getIngredients(RecipeIngredientRole.OUTPUT).stream()
                .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow()).toList();
            scene.check("Пара входа и выхода " + id, inputs.size() == 1 && outputs.size() == 1);
            if (inputs.size() != 1 || outputs.size() != 1) continue;
            var raw = inputs.getFirst();
            var named = outputs.getFirst();
            String key = "fluid.destroy_extras." + id.getPath();
            String label = Component.translatable(key).getString();
            scene.check("JEI " + id + " " + named.getHoverName().getString() + " " + named.getAmount(),
                !label.isBlank() && !key.equals(label) && named.getHoverName().getString().contains(label)
                    && id.equals(BuiltInRegistries.FLUID.getKey(named.getFluid()))
                    && named.getAmount() == sample.getValue() && raw.getAmount() == sample.getValue()
                    && DestroyFluids.isMixture(raw) && raw.get(DestroyDataComponents.MIXTURE) != null
                    && FluidStack.matches(IdentifiedFluids.asMixture(named), raw)
                    && FluidStack.matches(IdentifiedFluids.identify(raw), named));
        }
        for (String name : List.of("air", "uv", "iron")) {
            scene.check("JEI процесс " + name, pages.containsKey(pageId(name)));
        }
        var air = pages.get(pageId("air"));
        if (air == null) return;
        var slots = manager.getRecipeIngredients(category, air);
        var gases = slots.getIngredients(RecipeIngredientRole.OUTPUT).stream()
            .map(i -> i.getIngredient(NeoForgeTypes.FLUID_STACK).orElseThrow())
            .collect(Collectors.toMap(f -> BuiltInRegistries.FLUID.getKey(f.getFluid()), FluidStack::getAmount));
        scene.check("JEI сбор воздуха " + gases, slots.getIngredients(RecipeIngredientRole.INPUT).isEmpty()
            && gases.equals(Map.of(DestroyExtras.rl("nitrogen"), 781, DestroyExtras.rl("oxygen"), 219)));
    }

    private static ResourceLocation pageId(String name) {
        return DestroyExtras.rl("chemical_process/" + name);
    }
}
