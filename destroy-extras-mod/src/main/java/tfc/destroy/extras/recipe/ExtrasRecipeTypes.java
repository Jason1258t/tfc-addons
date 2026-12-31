package tfc.destroy.extras.recipe;

import com.simibubi.create.foundation.recipe.IRecipeTypeInfo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.minecraft.core.registries.Registries;
import tfc.destroy.extras.DestroyExtras;
import tfc.destroy.extras.separation.SeparationRecipe;

/** Типы машин Extras не подменяют штатные рецепты Destroy. */
public final class ExtrasRecipeTypes {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
        DeferredRegister.create(Registries.RECIPE_SERIALIZER, DestroyExtras.MOD_ID);
    private static final DeferredRegister<RecipeType<?>> TYPES =
        DeferredRegister.create(Registries.RECIPE_TYPE, DestroyExtras.MOD_ID);

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<SeparationRecipe>> SEPARATION_SERIALIZER =
        SERIALIZERS.register("separation", SeparationRecipe.Serializer::new);
    public static final DeferredHolder<RecipeType<?>, RecipeType<SeparationRecipe>> SEPARATION_TYPE =
        TYPES.register("separation", () -> RecipeType.simple(DestroyExtras.rl("separation")));

    public static final ResourceLocation ELECTROLYSIS_ID = DestroyExtras.rl("electrolysis");
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<MembraneElectrolysisRecipe>> ELECTROLYSIS_SERIALIZER =
        SERIALIZERS.register("electrolysis", MembraneElectrolysisRecipe.Serializer::new);
    public static final DeferredHolder<RecipeType<?>, RecipeType<MembraneElectrolysisRecipe>> ELECTROLYSIS_TYPE =
        TYPES.register("electrolysis", () -> RecipeType.simple(ELECTROLYSIS_ID));

    public static final ResourceLocation ETCHING_ID = DestroyExtras.rl("etching");
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<EtchingRecipe>> ETCHING_SERIALIZER =
        SERIALIZERS.register("etching", EtchingRecipe.Serializer::new);
    public static final DeferredHolder<RecipeType<?>, RecipeType<EtchingRecipe>> ETCHING_TYPE =
        TYPES.register("etching", () -> RecipeType.simple(ETCHING_ID));

    public static final ResourceLocation METALLURGY_ID = DestroyExtras.rl("metallurgy");
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<MetallurgyRecipe>> METALLURGY_SERIALIZER =
        SERIALIZERS.register("metallurgy", MetallurgyRecipe.Serializer::new);
    public static final DeferredHolder<RecipeType<?>, RecipeType<MetallurgyRecipe>> METALLURGY_TYPE =
        TYPES.register("metallurgy", () -> RecipeType.simple(METALLURGY_ID));

    public static final IRecipeTypeInfo METALLURGY = new IRecipeTypeInfo() {
        @Override public ResourceLocation getId() { return METALLURGY_ID; }
        @Override @SuppressWarnings("unchecked") public <T extends RecipeSerializer<?>> T getSerializer() { return (T) METALLURGY_SERIALIZER.get(); }
        @Override @SuppressWarnings("unchecked") public <I extends RecipeInput, R extends Recipe<I>> RecipeType<R> getType() { return (RecipeType<R>) METALLURGY_TYPE.get(); }
    };

    public static final IRecipeTypeInfo ETCHING = new IRecipeTypeInfo() {
        @Override
        public ResourceLocation getId() {
            return ETCHING_ID;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends RecipeSerializer<?>> T getSerializer() {
            return (T) ETCHING_SERIALIZER.get();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <I extends RecipeInput, R extends Recipe<I>> RecipeType<R> getType() {
            return (RecipeType<R>) ETCHING_TYPE.get();
        }
    };

    public static final IRecipeTypeInfo ELECTROLYSIS = new IRecipeTypeInfo() {
        @Override
        public ResourceLocation getId() {
            return ELECTROLYSIS_ID;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends RecipeSerializer<?>> T getSerializer() {
            return (T) ELECTROLYSIS_SERIALIZER.get();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <I extends RecipeInput, R extends Recipe<I>> RecipeType<R> getType() {
            return (RecipeType<R>) ELECTROLYSIS_TYPE.get();
        }
    };

    private ExtrasRecipeTypes() {}

    public static void register(IEventBus modBus) {
        SERIALIZERS.register(modBus);
        TYPES.register(modBus);
    }
}
