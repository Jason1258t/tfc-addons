package frontier;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import frontier.CheeseBarrel.Barrel;
import frontier.CheeseBarrel.Stage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.neoforged.neoforge.fluids.FluidStack;

import static frontier.CheeseBarrel.SLOT;

/** Second seal of the same order. Only the TFC barrel can turn the cloth into curds. */
final class CheeseCurd {
    private static final String KEY = "FrontierCheeseCurd";
    private static final int PORTION = 1000, DURATION = 1000;
    private static final ResourceLocation RECIPE = ResourceLocation.parse("firmalife:barrel_sealed/food/milk_curd");
    private static final ResourceLocation CLOTH = ResourceLocation.parse("firmalife:cheesecloth");
    private static final ResourceLocation CURD = ResourceLocation.parse("firmalife:food/milk_curd");
    private static final ResourceLocation MILK = ResourceLocation.parse("tfc:curdled_milk");
    private static final JsonElement EXPECTED = JsonParser.parseString("""
            {"type":"tfc:barrel_sealed","duration":1000,
             "input_fluid":{"fluid":"tfc:curdled_milk","amount":1000},
             "input_item":{"item":"firmalife:cheesecloth","count":1},
             "output_fluid":{"id":"firmalife:whey","amount":1000},
             "output_item":{"id":"firmalife:food/milk_curd","count":1}}
            """);

    private CheeseCurd() {}

    private static Recipe<?> recipe(ServerLevel level) throws ReflectiveOperationException {
        return CheeseBarrel.recipe(level,RECIPE,EXPECTED);
    }

    private static boolean cloth(ItemStack stack) {
        return !stack.isEmpty() && stack.getCount()<=stack.getMaxStackSize()
                && CLOTH.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())) && stack.getComponentsPatch().isEmpty();
    }

    static int required(ServerLevel level,BlockPos pos,UUID order) {
        try {
            if (CheeseBarrel.stage(level,pos,order)!=Stage.DONE || recipe(level)==null) return 0;
            var barrel = CheeseBarrel.barrel(level,pos,true);
            return barrel==null ? 0 : barrel.fluid().getAmount()/PORTION;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return 0;
        }
    }

    static boolean ready(ServerLevel level,BlockPos pos,UUID order,ItemStack stack) {
        try {
            if (!cloth(stack)) return false;
            int count = required(level,pos,order);
            if (count==0 || stack.getCount()<count) return false;
            var barrel = CheeseBarrel.barrel(level,pos,true);
            return barrel!=null && DairyTfc.read(barrel.entity(),"getRecipe")==null
                    && CheeseBarrel.selected(level,barrel,stack.copyWithCount(count),recipe(level),RECIPE);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    private static CompoundTag receipt(ServerLevel level,BlockPos pos,UUID order,int amount,long first,long second,boolean collected) {
        var tag = CheeseBarrel.receipt(level,pos,order,second,amount);
        tag.putLong("First",first);
        tag.putBoolean("Collected",collected);
        return tag;
    }

    /** As with the first seal, stop automatic retries before entering. Opening itself changes the batch. */
    static boolean start(ServerLevel level,BlockPos pos,UUID order,ItemStack cargo) {
        try {
            if (!level.getServer().isSameThread() || !ready(level,pos,order,cargo)) return false;
            var barrel = CheeseBarrel.barrel(level,pos,true);
            if (barrel==null || cargo.getCount()!=barrel.fluid().getAmount()/PORTION) return false;
            var expected = recipe(level);
            if (expected==null) return false;
            var be = barrel.entity();
            long first = (long)DairyTfc.read(be,"getSealedTick");
            var milk = barrel.fluid().copy();
            CheeseBarrel.toggle(level,pos,be);
            var open = CheeseBarrel.barrel(level,pos,false);
            if (open==null || open.entity()!=be || !FluidStack.matches(milk,open.fluid())
                    || !open.items().getStackInSlot(SLOT).isEmpty()
                    || !open.items().insertItem(SLOT,cargo.copy(),true).isEmpty()
                    || !CheeseBarrel.transfer(open,cargo) || DairyTfc.read(be,"getRecipe")!=expected) return false;
            CheeseBarrel.toggle(level,pos,be);
            var sealed = CheeseBarrel.barrel(level,pos,true);
            if (sealed==null || sealed.entity()!=be || !FluidStack.matches(milk,sealed.fluid())) return false;
            long second = (long)DairyTfc.read(be,"getSealedTick");
            CheeseBarrel.write(be,KEY,receipt(level,pos,order,milk.getAmount(),first,second,false));
            return stage(level,pos,order)==Stage.WAITING;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }

    private static boolean bound(ServerLevel level,BlockPos pos,UUID order,Barrel barrel,boolean collected)
            throws ReflectiveOperationException {
        if (barrel==null || order==null || LandBook.NONE.equals(order)) return false;
        var be = barrel.entity();
        var data = SownStrip.marker(be);
        var tag = data.getCompound(KEY);
        long first = tag.getLong("First"), second = tag.getLong("Sealed");
        int amount = barrel.fluid().getAmount();
        return first>=0 && second-first>CheeseBarrel.DURATION && CheeseBarrel.now()>=second
                && (long)DairyTfc.read(be,"getSealedTick")== (collected ? 0 : second)
                && (long)DairyTfc.read(be,"getRecipeTick")== (collected ? -1 : second)
                && CheeseBarrel.receipt(level,pos,order,first,amount).equals(data.get(CheeseBarrel.KEY))
                && receipt(level,pos,order,amount,first,second,collected).equals(tag);
    }

    private static boolean whey(Barrel barrel,Recipe<?> expected) {
        return expected!=null && FluidStack.isSameFluidSameComponents(
                (FluidStack)DairyTfc.read(expected,"getOutputFluid"),barrel.fluid());
    }

    // TFC may sanitize the creation date in place even during a read. Only inspect a detached image.
    private static Tag fresh(ServerLevel level,ItemStack stack,int count) {
        if (stack.getCount()!=count || !CURD.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) return null;
        var sample = KitchenReadiness.detached(level,stack);
        if (CourierFood.inspect(sample,CourierFood.NONE)!=CourierFood.State.FRESH) return null;
        var image = sample.save(level.registryAccess());
        return CourierFood.date(image)>=0 ? image : null;
    }

    static Stage stage(ServerLevel level,BlockPos pos,UUID order) {
        try {
            if (CheeseBarrel.chunk(level,pos)==null) return Stage.UNLOADED;
            var barrel = CheeseBarrel.barrel(level,pos,true);
            if (!bound(level,pos,order,barrel,false)) return Stage.HELD;
            var expected = recipe(level);
            if (expected==null) return Stage.HELD;
            var slot = barrel.items().getStackInSlot(SLOT);
            int count = barrel.fluid().getAmount()/PORTION;
            if (cloth(slot) && slot.getCount()==count && DairyTfc.read(barrel.entity(),"getRecipe")==expected
                    && MILK.equals(BuiltInRegistries.FLUID.getKey(barrel.fluid().getFluid()))
                    && barrel.fluid().getComponentsPatch().isEmpty()) return Stage.WAITING;
            long second = (long)DairyTfc.read(barrel.entity(),"getSealedTick");
            return CheeseBarrel.now()-second>DURATION && whey(barrel,expected)
                    && DairyTfc.read(barrel.entity(),"getRecipe")==null && fresh(level,slot,count)!=null
                    ? Stage.DONE : Stage.HELD;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return Stage.HELD;
        }
    }

    /** Always retain the returned cargo, even if collected() fails after a physical transfer. */
    static ItemStack collect(ServerLevel level,BlockPos pos,UUID order) {
        var taken = ItemStack.EMPTY;
        try {
            if (!level.getServer().isSameThread() || stage(level,pos,order)!=Stage.DONE) return taken;
            var barrel = CheeseBarrel.barrel(level,pos,true);
            if (barrel==null) return taken;
            var be = barrel.entity();
            var whey = barrel.fluid().copy();
            int count = whey.getAmount()/PORTION;
            var image = fresh(level,barrel.items().getStackInSlot(SLOT),count);
            if (image==null) return taken;
            var tag = SownStrip.marker(be).getCompound(KEY);
            CheeseBarrel.toggle(level,pos,be);
            var open = CheeseBarrel.barrel(level,pos,false);
            if (open==null || open.entity()!=be || !FluidStack.matches(whey,open.fluid())
                    || !image.equals(fresh(level,open.items().getStackInSlot(SLOT),count))
                    || !image.equals(fresh(level,open.items().extractItem(SLOT,count,true),count))) return taken;
            taken = open.items().extractItem(SLOT,count,false);
            var after = CheeseBarrel.barrel(level,pos,false);
            if (after!=null && after.entity()==be && FluidStack.matches(whey,after.fluid())
                    && after.items().getStackInSlot(SLOT).isEmpty() && image.equals(fresh(level,taken,count))
                    && tag.equals(SownStrip.marker(be).get(KEY))) {
                tag.putBoolean("Collected",true);
                CheeseBarrel.write(be,KEY,tag);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            // The caller must put an unconfirmed physical result on hold.
        }
        return taken;
    }

    static boolean collected(ServerLevel level,BlockPos pos,UUID order) {
        try {
            var barrel = CheeseBarrel.barrel(level,pos,false);
            return bound(level,pos,order,barrel,true) && barrel.items().getStackInSlot(SLOT).isEmpty()
                    && whey(barrel,recipe(level));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return false;
        }
    }
}
