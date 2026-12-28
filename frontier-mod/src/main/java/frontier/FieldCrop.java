package frontier;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Only the two single-block crops verified in the snapshot. No compile dependency on TFC. */
enum FieldCrop {
    CABBAGE("cabbage"), CARROT("carrot");

    final String id;
    FieldCrop(String id) { this.id = id; }

    private boolean matches(ItemStack stack, String path) {
        return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("tfc:" + path + "/" + id);
    }
    boolean seed(ItemStack stack) { return matches(stack, "seeds"); }
    boolean food(ItemStack stack) { return matches(stack, "food"); }

    record Weather(int hydration, float temperature) {}
    record Stage(int age, int max, float growth) {
        boolean mature() { return max > 0 && age == max && growth == 1f; }
    }

    private static Class<?> tfc(String name) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc." + name);
    }

    static Weather measure(ServerLevel level, BlockPos soil) throws ReflectiveOperationException {
        var farmland = tfc("common.blocks.soil.FarmlandBlock");
        if (!farmland.isInstance(level.getBlockState(soil).getBlock())
                || !tfc("common.blockentities.IFarmland").isInstance(level.getBlockEntity(soil))) return null;
        int moisture = (int) farmland.getMethod("getInstantHydration", Level.class, BlockPos.class)
                .invoke(null, level, soil);
        float temp = (float) tfc("util.climate.Climate").getMethod("getInstantTemperature", Level.class, BlockPos.class)
                .invoke(null, level, soil.above());
        return new Weather(moisture, temp);
    }

    private net.minecraft.world.level.block.Block block() {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:crop/" + id)).orElseThrow();
    }

    boolean suitable(ServerLevel level, BlockPos soil, Weather w) throws ReflectiveOperationException {
        var block = block();
        if (!block.defaultBlockState().canSurvive(level, soil.above()) || !Float.isFinite(w.temperature)) return false;
        var range = tfc("common.blocks.crop.CropBlock").getMethod("getClimateRange").invoke(block);
        return (boolean) range.getClass().getMethod("checkBoth", int.class, float.class, boolean.class)
                .invoke(range, w.hydration, w.temperature, false);
    }

    Stage stage(ServerLevel level, BlockPos plant) throws ReflectiveOperationException {
        var state = level.getBlockState(plant);
        var be = level.getBlockEntity(plant);
        if (!state.is(block()) || !tfc("common.blockentities.CropBlockEntity").isInstance(be)) return null;
        var type = tfc("common.blocks.crop.CropBlock");
        var age = (IntegerProperty) type.getMethod("getAgeProperty").invoke(state.getBlock());
        return new Stage(state.getValue(age), (int) type.getMethod("getMaxAge").invoke(state.getBlock()),
                (float) DairyTfc.read(be, "getGrowth"));
    }

    int seedSlot(Container chest) {
        for (int i = 1; i < chest.getContainerSize(); i++) {
            var stack = chest.getItem(i);
            if (seed(stack) && stack.getCount() <= stack.getMaxStackSize()) return i;
        }
        return -1;
    }

    int stock(Container chest) {
        int count = 0;
        for (int i = 2; i < chest.getContainerSize(); i++)
            if (food(chest.getItem(i))) count += chest.getItem(i).getCount();
        return count;
    }

    static FieldCrop choose(boolean cabbage, int cabbages, boolean carrot, int carrots) {
        if (cabbage && (!carrot || cabbages <= carrots)) return CABBAGE;
        return carrot ? CARROT : null;
    }

    // Before breaking leave room for both normal loot pools, even if the market slot fills during the walk.
    static boolean room(Container chest) {
        int free = 0;
        for (int i = 2; i < chest.getContainerSize(); i++) if (chest.getItem(i).isEmpty()) free++;
        return free >= (chest.getItem(1).isEmpty() ? 1 : 2);
    }

    /** Plan on detached stacks. Use F2's before/after checks for the single server-thread commit. */
    static boolean deposit(Container chest, HolderLookup.Provider lookup, List<ItemStack> cargo, boolean market,
                           Predicate<ItemStack> seed, Predicate<ItemStack> food) {
        var image = FarmInventory.copy(chest, chest.getContainerSize(), ignored -> -1);
        try {
            for (var item : cargo) {
                var rest = item.copy();
                if (seed.test(rest)) {
                    var reserve = image.get(1);
                    int space = reserve.isEmpty() ? rest.getMaxStackSize()
                            : ItemStack.isSameItemSameComponents(reserve, rest) ? reserve.getMaxStackSize() - reserve.getCount() : 0;
                    if (space > 0) image.put(rest.split(Math.min(space, rest.getCount())), 1, 2);
                } else if (market && food.test(rest) && image.get(0).isEmpty()) {
                    image.put(rest.split(1), 0, 1);
                }
                if (!rest.isEmpty()) image.put(rest, 2, chest.getContainerSize());
            }
        } catch (FarmMarket.Refusal full) {
            return false;
        }
        var changes = image.changes(chest, lookup);
        image.apply(chest, changes, lookup);
        return true;
    }
}
