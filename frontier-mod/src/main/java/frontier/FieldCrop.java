package frontier;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/** Crops verified in the snapshot. Order breaks ties at equal stock. No compile dependency on TFC. */
enum FieldCrop {
    CABBAGE("cabbage","капуста","капусты","капусту",true),
    CARROT("carrot","морковь","моркови","морковь",true),
    BARLEY("barley","ячмень","ячменя","ячмень",false),
    TOMATO("tomato","томат","томата","томат",false),
    PUMPKIN("pumpkin","тыква","тыквы","тыкву",false);

    final String id, label, genitive, accusative;
    // The farm counter currently prices cabbage and carrot produce only.
    final boolean marketable;

    FieldCrop(String id,String label,String genitive,String accusative,boolean marketable) {
        this.id=id;
        this.label=label;
        this.genitive=genitive;
        this.accusative=accusative;
        this.marketable=marketable;
    }

    private boolean matches(ItemStack stack, String path) {
        return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("tfc:" + path + "/" + id);
    }
    boolean seed(ItemStack stack) { return matches(stack, "seeds"); }
    boolean food(ItemStack stack) {
        return this==PUMPKIN ? !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("tfc:pumpkin")
                : matches(stack, "food");
    }
    boolean repeating() {return this==TOMATO || this==PUMPKIN;}
    static boolean support(ItemStack stack,net.minecraft.core.HolderLookup.Provider lookup) {
        if (!stack.is(net.minecraft.world.item.Items.STICK) || stack.getCount()>stack.getMaxStackSize()) return false;
        return stack.getComponentsPatch().isEmpty() || stack.getComponentsPatch().entrySet().size()==1
                && stack.save(lookup) instanceof net.minecraft.nbt.CompoundTag image && SurveyFunds.coldStick(image);
    }
    static int supportSlot(Container chest,net.minecraft.core.HolderLookup.Provider lookup) {
        for (int i=2;i<chest.getContainerSize();i++) if (support(chest.getItem(i),lookup)) return i;
        return -1;
    }
    static boolean tomatoTop(ServerLevel level,BlockPos plant) {
        if (!level.hasChunkAt(plant)) return false;
        var bottom=level.getBlockState(plant);
        var upper=level.getBlockState(plant.above());
        if (!bottom.is(TOMATO.block()) || !upper.is(bottom.getBlock())) return false;
        var definition=bottom.getBlock().getStateDefinition();
        var part=definition.getProperty("part");
        var stick=definition.getProperty("stick");
        return part!=null && stick!=null && "bottom".equalsIgnoreCase(bottom.getValue(part).toString())
                && "top".equalsIgnoreCase(upper.getValue(part).toString())
                && Boolean.TRUE.equals(bottom.getValue(stick)) && Boolean.TRUE.equals(upper.getValue(stick));
    }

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

    Object climateRange() throws ReflectiveOperationException {
        return tfc("common.blocks.crop.CropBlock").getMethod("getClimateRange").invoke(block());
    }

    boolean suitable(ServerLevel level, BlockPos soil, Weather w) throws ReflectiveOperationException {
        var block = block();
        if (!block.defaultBlockState().canSurvive(level, soil.above()) || !Float.isFinite(w.temperature)) return false;
        var range = climateRange();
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

    static FieldCrop planted(ServerLevel level,BlockPos soil) throws ReflectiveOperationException {
        var pos=soil.above();
        if (level.isEmptyBlock(pos)) return null;
        for (var candidate:values()) if (candidate.stage(level,pos)!=null) return candidate;
        throw new IllegalArgumentException("Проверьте культуру на грядке "+soil.toShortString());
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
        return choose(cabbage?cabbages:-1,carrot?carrots:-1,-1);
    }

    // One score per crop, only in memory. Negative scores exclude absent seeds and unsuitable climates.
    static FieldCrop choose(boolean grainFirst,int[] stock) {
        return grainFirst && stock[BARLEY.ordinal()]>=0 ? BARLEY : choose(stock);
    }

    static FieldCrop choose(int... stock) {
        FieldCrop best=null;
        for (var crop:values()) {
            if (crop.ordinal()>=stock.length) break;
            int amount=stock[crop.ordinal()];
            if (amount>=0 && (best==null || amount<stock[best.ordinal()])) best=crop;
        }
        return best;
    }

    // Before breaking leave room for both normal loot pools, even if the market slot fills during the walk.
    static boolean room(Container chest) {
        int free = 0;
        for (int i = 2; i < chest.getContainerSize(); i++) if (chest.getItem(i).isEmpty()) free++;
        return free >= (chest.getItem(1).isEmpty() ? 1 : 2);
    }

    private static final int PRIVATE_RESERVE=2, LOT_LIMIT=6;

    // Reading a creation date can update a shared TFC component. Inspect only a detached stream copy.
    private static long freshDate(ServerLevel level,ItemStack stack) {
        if (stack.isEmpty() || stack.getCount()>stack.getMaxStackSize()) return -1;
        for (var entry:stack.getComponentsPatch().entrySet()) {
            var key=BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
            if (key==null || !key.toString().equals("tfc:food") || entry.getValue().isEmpty()) return -1;
        }
        try {
            var sample=KitchenReadiness.detached(level,stack);
            return CourierFood.inspect(sample,CourierFood.NONE)==CourierFood.State.FRESH
                    ? CourierFood.date(sample.save(level.registryAccess())) : -1;
        } catch (RuntimeException | LinkageError unsupported) {
            return -1;
        }
    }

    boolean deposit(ServerLevel level,Container chest,List<ItemStack> cargo,boolean market,boolean surplus) {
        return deposit(chest,level.registryAccess(),cargo,market && marketable,this::seed,this::food,
                surplus && market && marketable ? stack->freshDate(level,stack) : null);
    }

    static boolean deposit(Container chest, HolderLookup.Provider lookup, List<ItemStack> cargo, boolean market,
                           Predicate<ItemStack> seed, Predicate<ItemStack> food) {
        return deposit(chest,lookup,cargo,market,seed,food,null);
    }

    // TFC's component equality can itself change a spoiled stack. Only compare matching fresh batches.
    private static void store(FarmInventory image,int size,ItemStack rest,long date,ToLongFunction<ItemStack> fresh) {
        if (date>=0) for (int i=2;i<size && !rest.isEmpty();i++) {
            var old=image.get(i);
            if (!old.is(rest.getItem()) || old.getCount()>=old.getMaxStackSize() || fresh.applyAsLong(old)!=date
                    || !ItemStack.isSameItemSameComponents(old,rest)) continue;
            image.put(rest.split(Math.min(rest.getCount(),old.getMaxStackSize()-old.getCount())),i,i+1);
        }
        for (int i=2;i<size && !rest.isEmpty();i++) if (image.get(i).isEmpty()) image.put(rest,i,i+1);
        if (!rest.isEmpty()) throw FarmMarket.fail("NO_SPACE");
    }

    /** Plan on detached stacks. Use F2's before/after checks for the single server-thread commit.
     * A non-null date reader selects the book's surplus policy. The legacy market command still offers one. */
    static boolean deposit(Container chest, HolderLookup.Provider lookup, List<ItemStack> cargo, boolean market,
                           Predicate<ItemStack> seed, Predicate<ItemStack> food,ToLongFunction<ItemStack> fresh) {
        int size=chest.getContainerSize();
        var image = FarmInventory.copy(chest, size, ignored -> -1);
        boolean offer=market && image.get(0).isEmpty();
        int keep=PRIVATE_RESERVE;
        long lot=-1;
        if (offer && fresh!=null) for (int i=2;i<size && keep>0;i++) {
            var old=image.get(i);
            if (food.test(old) && fresh.applyAsLong(old)>=0) keep=Math.max(0,keep-old.getCount());
        }
        try {
            for (var item : cargo) {
                var rest = item.copy();
                if (seed.test(rest)) {
                    var reserve = image.get(1);
                    int space = reserve.isEmpty() ? rest.getMaxStackSize()
                            : ItemStack.isSameItemSameComponents(reserve, rest) ? reserve.getMaxStackSize() - reserve.getCount() : 0;
                    if (space > 0) image.put(rest.split(Math.min(space, rest.getCount())), 1, 2);
                } else if (market && food.test(rest)) {
                    if (fresh!=null) {
                        long date=fresh.applyAsLong(rest);
                        if (offer && date>=0) {
                            var current=image.get(0);
                            int room=Math.min(LOT_LIMIT,rest.getMaxStackSize())-current.getCount();
                            int sell=Math.min(room,rest.getCount()-keep);
                            keep=Math.max(0,keep-rest.getCount());
                            if (sell>0 && (current.isEmpty() || date==lot && ItemStack.isSameItemSameComponents(current,rest))) {
                                image.put(rest.split(sell),0,1);
                                lot=date;
                            }
                        }
                        store(image,size,rest,date,fresh);
                        continue;
                    }
                    if (image.get(0).isEmpty()) image.put(rest.split(1), 0, 1);
                }
                if (!rest.isEmpty()) image.put(rest, 2, size);
            }
        } catch (FarmMarket.Refusal full) {
            return false;
        }
        var changes = image.changes(chest, lookup);
        image.apply(chest, changes, lookup);
        return true;
    }
}
