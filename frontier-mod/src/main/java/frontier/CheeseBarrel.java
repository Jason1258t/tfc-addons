package frontier;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.neoforged.neoforge.items.IItemHandler;

/** The caller owns the route, permissions and cargo. TFC owns the sealed inventory and the entire timer. */
final class CheeseBarrel {
    enum Stage { UNLOADED, WAITING, DONE, HELD }
    private static final ResourceLocation RECIPE = ResourceLocation.parse("firmalife:barrel_sealed/curdled_milk");
    private static final ResourceLocation RENNET = ResourceLocation.parse("firmalife:rennet");
    static final String KEY = "FrontierCheese";
    static final int SLOT = 2, DURATION = 4000;
    private static final int PORTION = 2000;

    // Exact Recipe.CODEC payload observed by F0. Do not start a changed or replaced datapack recipe.
    private static final JsonElement EXPECTED = JsonParser.parseString("""
            {"type":"tfc:barrel_sealed","duration":4000,
             "input_fluid":{"fluid":"minecraft:milk","amount":2000},
             "input_item":{"item":"firmalife:rennet","count":1},
             "output_fluid":{"id":"tfc:curdled_milk","amount":2000}}
            """);

    private CheeseBarrel() {}

    private static Class<?> tfc(String suffix) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc.common." + suffix);
    }

    private static Recipe<?> recipe(ServerLevel level) throws ReflectiveOperationException {
        return recipe(level,RECIPE,EXPECTED);
    }

    static Recipe<?> recipe(ServerLevel level,ResourceLocation id,JsonElement json) throws ReflectiveOperationException {
        var entry = level.getRecipeManager().byKey(id).orElseThrow().value();
        if (!tfc("recipes.SealedBarrelRecipe").isInstance(entry)) return null;
        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        return json.equals(Recipe.CODEC.encodeStart(ops,entry).getOrThrow()) ? entry : null;
    }

    record Barrel(BlockEntity entity, IItemHandler items, FluidStack fluid) {}

    static LevelChunk chunk(ServerLevel level,BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
    }

    private static Barrel inspect(ServerLevel level,BlockPos pos,boolean sealed) throws ReflectiveOperationException {
        var barrel = barrel(level,pos,sealed);
        if (barrel!=null && !sealed && (!barrel.items.getStackInSlot(SLOT).isEmpty()
                || !DairyTfc.poured(DairyTfc.tank(barrel.entity),barrel.fluid.getAmount()-DairyTfc.PORTION))) return null;
        return barrel;
    }

    static Barrel barrel(ServerLevel level,BlockPos pos,boolean sealed) throws ReflectiveOperationException {
        var b = physical(level,pos,sealed);
        return b!=null && (b.fluid.getAmount()==PORTION || b.fluid.getAmount()==2*PORTION) ? b : null;
    }

    // Shared tank and inventory checks. Each recipe owns its allowed input and residual volumes.
    static Barrel physical(ServerLevel level,BlockPos pos,boolean sealed) throws ReflectiveOperationException {
        var loaded = chunk(level,pos);
        if (loaded == null) return null;
        var be = loaded.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
        if (!tfc("blockentities.BarrelBlockEntity").isInstance(be) || be.isRemoved() || be.getLevel()!=level) return null;
        var state = loaded.getBlockState(pos);
        if (be.getBlockState()!=state || !FieldGround.kind(state,"wood/barrel")) return null;
        var properties = state.getBlock().getStateDefinition();
        if (state.getValue(properties.getProperty("facing")) != Direction.UP
                || !Boolean.valueOf(sealed).equals(state.getValue(properties.getProperty("sealed")))
                || !Boolean.FALSE.equals(state.getValue(properties.getProperty("powered")))
                || !Boolean.FALSE.equals(state.getValue(properties.getProperty("rack")))) return null;
        var tank = DairyTfc.tank(be);
        if (!(tank instanceof IItemHandler items) || items.getSlots()!=3 || tank.getTanks()!=1
                || !items.getStackInSlot(0).isEmpty() || !items.getStackInSlot(1).isEmpty()) return null;
        // TFC can put queued excess into the ingredient slot. Inspect without encoding anyone's food.
        var excess = tank.getClass().getDeclaredField("excess");
        if (!excess.trySetAccessible() || !((List<?>)excess.get(tank)).isEmpty()) return null;
        return new Barrel(be,items,tank.getFluidInTank(0));
    }

    static int required(ServerLevel level,BlockPos pos) {
        try {
            var barrel = inspect(level,pos,false);
            return barrel == null || recipe(level) == null ? 0 : barrel.fluid.getAmount()/PORTION;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return 0;
        }
    }

    private static boolean rennet(ItemStack stack) {
        return !stack.isEmpty() && stack.getCount()<=stack.getMaxStackSize()
                && RENNET.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())) && stack.getComponentsPatch().isEmpty();
    }

    // KubeJS adds incompatible kjs$self() return types to two parents of BarrelInventory.
    // Use a real detached, open barrel even for the cloth preview while the source is sealed.
    static boolean selected(ServerLevel level,Barrel barrel,ItemStack offered,Recipe<?> expected,ResourceLocation id)
            throws ReflectiveOperationException {
        var input = tfc("recipes.input.BarrelInventory");
        var original=barrel.entity();
        var state=original.getBlockState();
        if (!(state.getBlock().getStateDefinition().getProperty("sealed") instanceof BooleanProperty sealed)
                || expected==null || offered.isEmpty() || barrel.fluid().isEmpty()) return false;
        var isolated=original.getType().create(original.getBlockPos(),state.setValue(sealed,false));
        if (isolated==null || isolated==original || isolated.hasLevel() || isolated.getClass()!=original.getClass()) return false;
        var preview=DairyTfc.tank(isolated);
        if (!input.isInstance(preview) || preview==barrel.items() || !(preview instanceof IItemHandler items)
                || items.getSlots()!=3 || preview.getTanks()!=1 || !preview.getFluidInTank(0).isEmpty()) return false;
        for (int i=0;i<3;i++) if (!items.getStackInSlot(i).isEmpty()) return false;
        if (preview.fill(barrel.fluid().copy(),IFluidHandler.FluidAction.EXECUTE)!=barrel.fluid().getAmount()
                || !items.insertItem(SLOT,offered.copy(),false).isEmpty()
                || !ItemStack.matches(items.getStackInSlot(SLOT),offered)
                || !FluidStack.matches(preview.getFluidInTank(0),barrel.fluid())) return false;
        var get = tfc("recipes.BarrelRecipe").getMethod("get",Level.class,Supplier.class,input);
        var types = tfc("recipes.TFCRecipeTypes");
        var match = (RecipeHolder<?>)get.invoke(null,level,types.getField("BARREL_SEALED").get(null),preview);
        return match!=null && id.equals(match.id()) && match.value()==expected
                && get.invoke(null,level,types.getField("BARREL_INSTANT").get(null),preview)==null
                && get.invoke(null,level,types.getField("BARREL_INSTANT_FLUID").get(null),preview)==null;
    }

    static boolean ready(ServerLevel level,BlockPos pos,ItemStack stack) {
        try {
            if (!rennet(stack)) return false;
            var barrel = inspect(level,pos,false);
            if (barrel == null) return false;
            int count = barrel.fluid.getAmount()/PORTION;
            if (stack.getCount()<count) return false;
            var offered = stack.copyWithCount(count);
            var expected = recipe(level);
            return expected!=null && barrel.items.insertItem(SLOT,offered,true).isEmpty()
                    && selected(level,barrel,offered,expected,RECIPE);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    static CompoundTag receipt(ServerLevel level,BlockPos pos,UUID order,long tick,int amount) {
        var tag = new CompoundTag();
        tag.putUUID("Order",order);
        tag.putString("Dimension",level.dimension().location().toString());
        tag.putLong("Barrel",pos.asLong());
        tag.putLong("Sealed",tick);
        tag.putInt("Amount",amount);
        return tag;
    }

    static void write(BlockEntity be,String key,CompoundTag receipt) {
        var data = SownStrip.marker(be);
        data.put(key,receipt);
        be.setComponents(DataComponentMap.builder().addAll(be.components())
                .set(DataComponents.CUSTOM_DATA,CustomData.of(data)).build());
        be.setChanged();
    }

    static void toggle(ServerLevel level,BlockPos pos,BlockEntity be) throws ReflectiveOperationException {
        tfc("blocks.devices.BarrelBlock").getMethod("toggleSeal",Level.class,BlockPos.class,BlockState.class)
                .invoke(null,level,pos,be.getBlockState());
    }

    static boolean transfer(Barrel barrel,ItemStack cargo) {
        var offered = cargo.copy();
        boolean inserted = false;
        try {
            inserted = barrel.items.insertItem(SLOT,offered.copy(),false).isEmpty();
        } finally {
            var inSlot = barrel.items.getStackInSlot(SLOT);
            if (inserted) cargo.shrink(offered.getCount());
            else if (ItemStack.isSameItemSameComponents(offered,inSlot))
                cargo.shrink(Math.min(offered.getCount(),inSlot.getCount()));
        }
        return inserted && ItemStack.matches(offered,barrel.items.getStackInSlot(SLOT));
    }

    /** The caller must hold the order before entry. An empty hand after a failed start requires inspection. */
    static boolean start(ServerLevel level,BlockPos pos,UUID order,ItemStack cargo) {
        try {
            if (!level.getServer().isSameThread() || order==null || order.equals(LandBook.NONE)
                    || !ready(level,pos,cargo)) return false;
            var barrel = inspect(level,pos,false);
            if (barrel==null || cargo.getCount()!=barrel.fluid.getAmount()/PORTION) return false;
            var be = barrel.entity;
            var previous = SownStrip.marker(be).getCompound(KEY);
            if (previous.hasUUID("Order") && order.equals(previous.getUUID("Order"))) return false;
            var expected = recipe(level);
            if (expected==null) return false;
            int amount = barrel.fluid.getAmount();
            if (!transfer(barrel,cargo) || DairyTfc.read(be,"getRecipe")!=expected) return false;
            toggle(level,pos,be);
            var sealed = inspect(level,pos,true);
            if (sealed==null || sealed.entity!=be || sealed.fluid.getAmount()!=amount) return false;
            long tick = (long)DairyTfc.read(be,"getSealedTick");
            write(be,KEY,receipt(level,pos,order,tick,amount));
            return stage(level,pos,order)==Stage.WAITING;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    static Stage stage(ServerLevel level,BlockPos pos,UUID order) {
        try {
            if (chunk(level,pos)==null) return Stage.UNLOADED;
            var barrel = inspect(level,pos,true);
            if (barrel==null || order==null || order.equals(LandBook.NONE)) return Stage.HELD;
            var be = barrel.entity;
            long tick = (long)DairyTfc.read(be,"getSealedTick");
            long now = now();
            int amount = barrel.fluid.getAmount();
            if (tick<0 || now<tick || (long)DairyTfc.read(be,"getRecipeTick")!=tick
                    || !receipt(level,pos,order,tick,amount).equals(SownStrip.marker(be).get(KEY))) return Stage.HELD;
            var expected = recipe(level);
            if (expected==null) return Stage.HELD;
            var slot = barrel.items.getStackInSlot(SLOT);
            if (rennet(slot) && slot.getCount()==amount/PORTION && DairyTfc.read(be,"getRecipe")==expected
                    && DairyTfc.poured(DairyTfc.tank(be),amount-DairyTfc.PORTION)) return Stage.WAITING;
            var output = (FluidStack)DairyTfc.read(expected,"getOutputFluid");
            return now-tick>DURATION && slot.isEmpty() && FluidStack.isSameFluidSameComponents(output,barrel.fluid)
                    ? Stage.DONE : Stage.HELD;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return Stage.HELD;
        }
    }

    static long now() throws ReflectiveOperationException {
        var clock = Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        return (long)DairyTfc.read(clock,"getTicks");
    }
}
