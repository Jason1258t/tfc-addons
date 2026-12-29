package frontier;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import frontier.CheeseBarrel.Barrel;
import frontier.CheeseBarrel.Stage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;

import static frontier.CheeseBarrel.SLOT;

/** One signed four-curd lot, one wheel. The caller retains the fourth curd, owns both locations
 * and persists the original order and creation date before taking a three-curd load. */
record CheeseWheelBatch(UUID order, BlockPos source, BlockPos receiver, int saltWater, long created) {
    private static final String KEY="FrontierGouda", USED="FrontierGoudaUsed";
    private static final int DOSE=750, DURATION=16000;
    private static final ResourceLocation RECIPE=ResourceLocation.parse("firmalife:barrel_sealed/gouda_wheel");
    private static final ResourceLocation WATER=ResourceLocation.parse("tfc:salt_water");
    private static final ResourceLocation CURD=ResourceLocation.parse("firmalife:food/milk_curd");
    private static final ResourceLocation WHEEL=ResourceLocation.parse("firmalife:gouda_wheel");
    private static final JsonElement EXPECTED=JsonParser.parseString("""
            {"type":"tfc:barrel_sealed","duration":16000,
             "input_fluid":{"fluid":"tfc:salt_water","amount":750},
             "input_item":{"type":"tfc:and","count":3,
                "children":[{"item":"firmalife:food/milk_curd"},{"type":"tfc:not_rotten"}]},
             "output_item":{"id":"firmalife:gouda_wheel","count":1}}
            """);

    CheeseWheelBatch {
        if (order==null || LandBook.NONE.equals(order) || source==null || receiver==null || source.equals(receiver)
                || saltWater!=DOSE && saltWater!=1000 || created<0)
            throw new IllegalArgumentException("Проверьте партию творога и вторую бочку с солёной водой");
        source=source.immutable();
        receiver=receiver.immutable();
    }

    private static Recipe<?> recipe(ServerLevel level) throws ReflectiveOperationException {
        return CheeseBarrel.recipe(level,RECIPE,EXPECTED);
    }

    private static boolean contains(Barrel b,int amount) {
        if (b==null) return false;
        var f=b.fluid();
        return amount==0 ? f.isEmpty() : f.getAmount()==amount && f.getComponentsPatch().isEmpty()
                && WATER.equals(BuiltInRegistries.FLUID.getKey(f.getFluid()));
    }

    static int saltWater(ServerLevel level,BlockPos pos) {
        try {
            var b=CheeseBarrel.physical(level,pos,false);
            if ((!contains(b,DOSE) && !contains(b,1000)) || !b.items().getStackInSlot(SLOT).isEmpty()
                    || recipe(level)==null) return 0;
            var data=SownStrip.marker(b.entity());
            if (data.contains(KEY) && !data.getCompound(KEY).getBoolean("Collected")) return 0;
            return b.fluid().getAmount();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return 0;
        }
    }

    // TFC is strict at both edges. At tick 16000 the barrel has not assembled the wheel yet.
    static boolean lasts(long sealed,long expiry) {
        return sealed>=0 && expiry>sealed && expiry-sealed>DURATION+1;
    }

    private ItemStack curds(ServerLevel level,ItemStack stack,long sealed) throws ReflectiveOperationException {
        if (stack.getCount()!=3 && stack.getCount()!=4 || !CURD.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())))
            return ItemStack.EMPTY;
        var sample=KitchenReadiness.detached(level,stack);
        if (CourierFood.inspect(sample,created)!=CourierFood.State.FRESH) return ItemStack.EMPTY;
        var cap=Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
        var food=cap.getMethod("get",ItemStack.class).invoke(null,sample);
        var image=(CompoundTag)sample.save(level.registryAccess());
        var components=image.getCompound("components");
        if (CourierFood.date(image)!=created || components.size()!=1 || components.getCompound("tfc:food").size()!=1
                || created>(long)cap.getMethod("getRoundedCreationDate").invoke(null)
                || !lasts(sealed,(long)DairyTfc.read(food,"getRottenDate"))) return ItemStack.EMPTY;
        return sample.copyWithCount(3);
    }

    private Barrel whey(ServerLevel level) throws ReflectiveOperationException {
        if (!CheeseCurd.collected(level,source,order)) return null;
        var b=CheeseBarrel.barrel(level,source,false);
        return b!=null && b.fluid().getAmount()==4000 ? b : null;
    }

    private Barrel origin(ServerLevel level) throws ReflectiveOperationException {
        var b=whey(level);
        if (b==null) return null;
        var data=SownStrip.marker(b.entity());
        var spent=data.getCompound(USED);
        if (data.contains(USED) && (!spent.hasUUID("Order") || order.equals(spent.getUUID("Order")))) return null;
        return b;
    }

    boolean ready(ServerLevel level,ItemStack stock) {
        try {
            if (saltWater(level,receiver)!=saltWater || origin(level)==null) return false;
            var preview=curds(level,stock,CheeseBarrel.now());
            var b=CheeseBarrel.physical(level,receiver,false);
            return b!=null && !preview.isEmpty() && b.items().insertItem(SLOT,preview,true).isEmpty()
                    && CheeseBarrel.selected(level,b,preview,recipe(level),RECIPE);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    CompoundTag receipt(String dimension,long tick,boolean collected) {
        var tag=new CompoundTag();
        tag.putUUID("Order",order);
        tag.putString("Dimension",dimension);
        tag.putLong("Source",source.asLong());
        tag.putLong("Barrel",receiver.asLong());
        tag.putInt("Amount",saltWater);
        tag.putLong("Created",created);
        tag.putLong("Sealed",tick);
        tag.putBoolean("Collected",collected);
        return tag;
    }

    private CompoundTag receipt(ServerLevel level,long tick,boolean collected) {
        return receipt(level.dimension().location().toString(),tick,collected);
    }

    boolean paired(String dimension,long now,CompoundTag used,CompoundTag target) {
        long tick=used.getLong("Sealed");
        return tick>=0 && tick<=now && receipt(dimension,tick,false).equals(used)
                && receipt(dimension,tick,target.getBoolean("Collected")).equals(target);
    }

    /** Cross-check both receipts, including the original open barrel and all its whey.
     * The caller separately verifies stage() or collected() for the receiving barrel. */
    boolean spent(ServerLevel level) {
        try {
            var from=whey(level);
            var chunk=CheeseBarrel.chunk(level,receiver);
            if (from==null || chunk==null) return false;
            var be=chunk.getBlockEntity(receiver,net.minecraft.world.level.chunk.LevelChunk.EntityCreationType.CHECK);
            return be!=null && !be.isRemoved() && paired(level.dimension().location().toString(),CheeseBarrel.now(),
                    SownStrip.marker(from.entity()).getCompound(USED),SownStrip.marker(be).getCompound(KEY));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    /** Hold the order before entry. After any failed physical step, retain the actual remaining cargo. */
    boolean start(ServerLevel level,ItemStack cargo) {
        try {
            if (!level.getServer().isSameThread() || cargo.getCount()!=3 || !ready(level,cargo)) return false;
            var from=origin(level);
            var open=CheeseBarrel.physical(level,receiver,false);
            var expected=recipe(level);
            if (from==null || !contains(open,saltWater) || !open.items().getStackInSlot(SLOT).isEmpty()
                    || expected==null || !CheeseBarrel.transfer(open,cargo)) return false;
            // Spend this lot once, including a failed seal. A new milk batch has a new order.
            CheeseBarrel.write(from.entity(),USED,receipt(level,CheeseBarrel.now(),false));
            if (DairyTfc.read(open.entity(),"getRecipe")!=expected) return false;
            CheeseBarrel.toggle(level,receiver,open.entity());
            var sealed=CheeseBarrel.physical(level,receiver,true);
            if (!contains(sealed,saltWater) || sealed.entity()!=open.entity()) return false;
            long tick=(long)DairyTfc.read(sealed.entity(),"getSealedTick");
            CheeseBarrel.write(sealed.entity(),KEY,receipt(level,tick,false));
            return spent(level) && stage(level)==Stage.WAITING;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    private static boolean wheel(ItemStack stack) {
        return stack.getCount()==1 && WHEEL.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))
                && stack.getComponentsPatch().isEmpty();
    }

    Stage stage(ServerLevel level) {
        try {
            if (CheeseBarrel.chunk(level,receiver)==null) return Stage.UNLOADED;
            var b=CheeseBarrel.physical(level,receiver,true);
            if (b==null) return Stage.HELD;
            var be=b.entity();
            long tick=(long)DairyTfc.read(be,"getSealedTick"),now=CheeseBarrel.now();
            if (tick<0 || now<tick || (long)DairyTfc.read(be,"getRecipeTick")!=tick
                    || !receipt(level,tick,false).equals(SownStrip.marker(be).get(KEY))) return Stage.HELD;
            var expected=recipe(level);
            if (expected==null) return Stage.HELD;
            var stack=b.items().getStackInSlot(SLOT);
            if (contains(b,saltWater) && stack.getCount()==3 && !curds(level,stack,tick).isEmpty()
                    && DairyTfc.read(be,"getRecipe")==expected) return Stage.WAITING;
            return now-tick>DURATION && contains(b,saltWater-DOSE) && wheel(stack)
                    && DairyTfc.read(be,"getRecipe")==null ? Stage.DONE : Stage.HELD;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return Stage.HELD;
        }
    }

    /** Keep any nonempty result in custody even on an unconfirmed extraction. */
    ItemStack collect(ServerLevel level) {
        var taken=ItemStack.EMPTY;
        try {
            if (!level.getServer().isSameThread() || stage(level)!=Stage.DONE) return taken;
            var b=CheeseBarrel.physical(level,receiver,true);
            if (b==null) return taken;
            var be=b.entity();
            long tick=(long)DairyTfc.read(be,"getSealedTick");
            CheeseBarrel.toggle(level,receiver,be);
            var open=CheeseBarrel.physical(level,receiver,false);
            if (!contains(open,saltWater-DOSE) || open.entity()!=be || !wheel(open.items().getStackInSlot(SLOT))
                    || !wheel(open.items().extractItem(SLOT,1,true))) return taken;
            taken=open.items().extractItem(SLOT,1,false);
            var after=CheeseBarrel.physical(level,receiver,false);
            if (wheel(taken) && contains(after,saltWater-DOSE) && after.entity()==be
                    && after.items().getStackInSlot(SLOT).isEmpty()
                    && receipt(level,tick,false).equals(SownStrip.marker(be).get(KEY)))
                CheeseBarrel.write(be,KEY,receipt(level,tick,true));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            // Let the caller put an unconfirmed transfer on hold.
        }
        return taken;
    }

    boolean collected(ServerLevel level) {
        try {
            var b=CheeseBarrel.physical(level,receiver,false);
            if (!contains(b,saltWater-DOSE) || !b.items().getStackInSlot(SLOT).isEmpty()) return false;
            var tag=SownStrip.marker(b.entity()).getCompound(KEY);
            long tick=tag.getLong("Sealed");
            return tick>=0 && CheeseBarrel.now()-tick>DURATION && receipt(level,tick,true).equals(tag)
                    && (long)DairyTfc.read(b.entity(),"getSealedTick")==0 && (long)DairyTfc.read(b.entity(),"getRecipeTick")==-1;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }
}
