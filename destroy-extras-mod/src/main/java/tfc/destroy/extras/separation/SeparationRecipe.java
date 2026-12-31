package tfc.destroy.extras.separation;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import tfc.destroy.extras.recipe.ExtrasRecipeTypes;

/** Порядок выходов физический: сбоку и вниз либо ярусы снизу вверх. */
public final class SeparationRecipe implements Recipe<RecipeInput> {
    private final FluidStack sample;
    private final String machine;
    private final SizedFluidIngredient feed;
    private final List<FluidStack> results;
    private final int duration;
    private final List<ResourceLocation> biomes;
    private final List<TagKey<Biome>> biomeTags;

    private SeparationRecipe(String machine, SizedFluidIngredient feed, List<FluidStack> results, int duration,
                             List<ResourceLocation> biomes, List<TagKey<Biome>> biomeTags) {
        this(machine, feed, results, duration, biomes, biomeTags, FluidStack.EMPTY);
    }

    static SeparationRecipe dynamic(String machine, FluidStack sample, List<FluidStack> results, int duration) {
        return new SeparationRecipe(machine, SizedFluidIngredient.of(sample.getFluid(), sample.getAmount()),
            results, duration, List.of(), List.of(), sample.copy());
    }

    private SeparationRecipe(String machine, SizedFluidIngredient feed, List<FluidStack> results, int duration,
                             List<ResourceLocation> biomes, List<TagKey<Biome>> biomeTags, FluidStack sample) {
        this.sample = sample;
        this.machine = machine;
        this.feed = feed;
        this.results = results.stream().map(FluidStack::copy).toList();
        this.duration = duration;
        this.biomes = List.copyOf(biomes);
        this.biomeTags = List.copyOf(biomeTags);
    }

    public String machine() { return machine; }
    public int duration() { return duration; }
    public int inputAmount() { return feed.amount(); }
    public List<ResourceLocation> biomes() { return biomes; }
    public List<TagKey<Biome>> biomeTags() { return biomeTags; }
    private boolean restricted() { return !biomes.isEmpty() || !biomeTags.isEmpty(); }

    // До первого серверного тика у порта ещё нет координат контроллера.
    // Не заполняем несбрасываемый вход жидкостью для непроверенного биома.
    private boolean allowedAt(Level level, BlockPos pos) {
        if (!restricted()) return true;
        if (pos == null) return false;
        var biome = level.getBiome(pos);
        return biome.unwrapKey().filter(k -> biomes.contains(k.location())).isPresent()
            || biomeTags.stream().anyMatch(biome::is);
    }

    public List<FluidStack> outputs() { return results.stream().map(FluidStack::copy).toList(); }
    public List<FluidStack> inputs() {
        if (!sample.isEmpty()) return List.of(sample.copy());
        return Arrays.stream(feed.getFluids()).map(f -> f.copyWithAmount(inputAmount())).toList();
    }

    public static boolean accepts(Level level, String machine, FluidStack feed) {
        return accepts(level, machine, feed, null);
    }
    public static boolean accepts(Level level, String machine, FluidStack feed, BlockPos pos) {
        return select(level, machine, feed, pos, false, FluidStack.EMPTY, null) != null;
    }
    public static SeparationRecipe find(Level level, String machine, FluidStack feed) {
        return find(level, machine, feed, null);
    }
    public static SeparationRecipe find(Level level, String machine, FluidStack feed, BlockPos pos) {
        return find(level, machine, feed, pos, FluidStack.EMPTY, null);
    }

    public static SeparationRecipe find(Level level, String machine, FluidStack feed, BlockPos pos,
                                        FluidStack started, SeparationRecipe cached) {
        return select(level, machine, feed, pos, true, started, cached);
    }
    private static SeparationRecipe select(Level level, String machine, FluidStack stack, BlockPos pos, boolean full,
                                           FluidStack started, SeparationRecipe cached) {
        if (level == null || stack.isEmpty()) return null;
        boolean prescribed = false;
        for (var holder : level.getRecipeManager().getAllRecipesFor(type())) {
            var r = holder.value();
            if (!machine.equals(r.machine) || !r.feed.ingredient().test(stack)) continue;
            prescribed = true;
            if (full && stack.getAmount() < r.inputAmount()) continue;
            if (r.allowedAt(level, pos)) return r;
        }
        if (prescribed) return null;
        // Пробная подача через трубу может составлять всего 1 мБ. Запуск ждёт объёма для всех отводов.
        int amount = full ? Math.min(stack.getAmount(), 1000) : 1000;
        if (!started.isEmpty() && started.getAmount() <= amount && FluidStack.isSameFluidSameComponents(stack, started)) {
            amount = started.getAmount();
        } else if (full && stack.getAmount() > 1000 && stack.getAmount() < 1005) {
            // В запасе останется достаточно жидкости даже для пяти отводов.
            amount = stack.getAmount() - 5;
        }
        if (cached != null && !cached.sample.isEmpty() && cached.machine.equals(machine)
            && cached.sample.getAmount() == amount && FluidStack.isSameFluidSameComponents(cached.sample, stack))
            return cached;
        return MixtureSeparation.plan(machine, stack.copyWithAmount(amount));
    }

    public static RecipeType<SeparationRecipe> type() { return ExtrasRecipeTypes.SEPARATION_TYPE.get(); }
    @Override public RecipeType<?> getType() { return type(); }
    @Override public RecipeSerializer<?> getSerializer() { return ExtrasRecipeTypes.SEPARATION_SERIALIZER.get(); }
    @Override public boolean isSpecial() { return true; }
    @Override public boolean matches(RecipeInput input, Level level) { return false; }
    @Override public boolean canCraftInDimensions(int w, int h) { return false; }
    @Override public ItemStack assemble(RecipeInput input, HolderLookup.Provider reg) { return ItemStack.EMPTY; }
    @Override public ItemStack getResultItem(HolderLookup.Provider reg) { return ItemStack.EMPTY; }

    public static final class Serializer implements RecipeSerializer<SeparationRecipe> {
        private static final MapCodec<SeparationRecipe> CODEC = RecordCodecBuilder.<SeparationRecipe>mapCodec(b -> b.group(
            Codec.STRING.fieldOf("machine").forGetter(r -> r.machine),
            SizedFluidIngredient.FLAT_CODEC.fieldOf("feed").forGetter(r -> r.feed),
            FluidStack.CODEC.listOf(1, 5).fieldOf("outputs").forGetter(r -> r.results),
            Codec.intRange(1, 72000).fieldOf("duration").forGetter(r -> r.duration),
            ResourceLocation.CODEC.listOf().optionalFieldOf("biomes", List.of()).forGetter(r -> r.biomes),
            TagKey.codec(Registries.BIOME).listOf().optionalFieldOf("biome_tags", List.of()).forGetter(r -> r.biomeTags)
        ).apply(b, SeparationRecipe::new)).validate(r -> {
            boolean valid = switch (r.machine) {
                case "centrifuge" -> r.results.size() == 2 && r.inputAmount() <= 1000 && !r.restricted();
                case "column" -> r.inputAmount() <= 4000;
                default -> false;
            };
            return valid && r.inputAmount() > 0 && r.results.stream().allMatch(f -> !f.isEmpty() && f.getAmount() <= 1000)
                ? DataResult.success(r) : DataResult.error(() -> "Invalid separation machine, ports or tank capacities");
        });
        @Override public MapCodec<SeparationRecipe> codec() { return CODEC; }
        @Override public StreamCodec<RegistryFriendlyByteBuf, SeparationRecipe> streamCodec() {
            return ByteBufCodecs.fromCodecWithRegistries(CODEC.codec());
        }
    }
}
