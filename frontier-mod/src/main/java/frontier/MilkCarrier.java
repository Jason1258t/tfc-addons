package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** One authorized trip. The job owns the actual single stack and checks route, land and worker.
 * TFC alone packs and unpacks the portable barrel. Keep the actual stack on any failed confirmation. */
final class MilkCarrier {
    private static final ResourceLocation OAK=ResourceLocation.parse("tfc:wood/barrel/oak");
    private static final ResourceLocation BARREL=ResourceLocation.parse("tfc:barrel");
    private static final String TFC="net.dries007.tfc.common.";
    static final int FULL=10000;
    private MilkCarrier() {}

    static boolean portion(int amount) {
        return amount>=2000 && amount<=FULL && amount%2000==0;
    }

    private static IFluidHandlerItem handler(ItemStack stack) {
        var handler=stack.getCapability(Capabilities.FluidHandler.ITEM);
        if (handler==null || !handler.getClass().getName().equals(TFC+"component.block.Barrel")
                || handler.getContainer()!=stack || handler.getTanks()!=1 || handler.getTankCapacity(0)!=FULL)
            throw new IllegalStateException("Нужна переносная бочка TFC на 10 вёдер");
        return handler;
    }

    // -1 is invalid. The actual component from drain still has the seal date and empty slots.
    private static int inspect(ItemStack stack) {
        try {
            if (stack.getCount()!=1 || !OAK.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))
                    || !stack.getItem().getClass().getName().equals(TFC+"items.BarrelBlockItem")) return -1;
            var key=BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(BARREL).orElseThrow();
            for (var entry:stack.getComponentsPatch().entrySet()) {
                if (entry.getValue().isEmpty() || entry.getKey()!=key && entry.getKey()!=DataComponents.MAX_STACK_SIZE) return -1;
            }
            var value=stack.get(key);
            var contents=handler(stack).getFluidInTank(0);
            if (value==null)
                return contents.isEmpty() && (stack.getComponentsPatch().isEmpty() || stack.getMaxStackSize()==4) ? 0 : -1;
            if (stack.getMaxStackSize()!=1 || !value.getClass().getName().equals(TFC+"component.block.BarrelComponent")
                    || (long)DairyTfc.read(value,"recipeTick")!=-1 || (long)DairyTfc.read(value,"sealedTick")<0) return -1;
            var items=(List<?>)DairyTfc.read(value,"itemContent");
            if (items.size()!=1 && items.size()!=3 || items.stream().anyMatch(i->!(i instanceof ItemStack s) || !s.isEmpty()))
                return -1;
            if (contents.isEmpty()) return 0;
            return portion(contents.getAmount()) && DairyTfc.Milk.contents(contents)==DairyTfc.Milk.COW.ordinal()
                    ? contents.getAmount() : -1;
        } catch (RuntimeException | LinkageError incompatible) {
            return -1;
        }
    }

    static boolean empty(ItemStack cargo) {return inspect(cargo)==0;}
    static boolean loaded(ItemStack cargo,int amount) {return portion(amount) && inspect(cargo)==amount;}
    static int amount(ItemStack cargo) {return Math.max(0,inspect(cargo));}

    private static MilkVat vat(ServerLevel level,BlockPos pos,UUID owner,DairyDestination source) {
        if (!level.getServer().isSameThread() || source==null || source.tap().equals(LandBook.NONE)
                || owner==null || owner.equals(LandBook.NONE)) return null;
        var chunk=CheeseBarrel.chunk(level,pos);
        if (chunk==null || !(chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK) instanceof MilkVat vat)
                || !vat.owner().equals(owner) || !vat.identity().equals(source.tap()) || DairyJob.occupied(level,pos)) return null;
        var parts=vat.sections();
        if (parts.size()*MilkVatLayout.UNIT!=source.capacity() || !parts.contains(pos)) return null;
        var low=pos;
        for (var p:parts) low=BlockPos.min(low,p);
        if (!low.equals(source.low())) return null;
        var pens=DairyPens.get(level);
        var pen=pens.receiver(pos);
        return !pens.quarantined() && (pen==null || pen.milk()==DairyTfc.Milk.COW) ? vat : null;
    }

    private static FluidStack reserve(MilkVat vat,int amount) {
        var fluid=vat.tank().getFluidInTank(0);
        return fluid.getAmount()>=amount && DairyTfc.Milk.contents(fluid)==DairyTfc.Milk.COW.ordinal()
                ? fluid.copyWithAmount(amount) : FluidStack.EMPTY;
    }

    static boolean ready(ServerLevel level,BlockPos tap,UUID owner,DairyDestination source,int amount,ItemStack cargo) {
        if (!portion(amount) || !empty(cargo)) return false;
        var vat=vat(level,tap,owner,source);
        if (vat==null) return false;
        var input=reserve(vat,amount);
        return !input.isEmpty() && handler(cargo.copy()).fill(input,SIMULATE)==amount;
    }

    static boolean take(ServerLevel level,BlockPos tap,UUID owner,DairyDestination source,int amount,ItemStack cargo) {
        if (!ready(level,tap,owner,source,amount,cargo)) return false;
        var vat=vat(level,tap,owner,source);
        if (vat==null) return false;
        var input=reserve(vat,amount);
        var filled=cargo.copy();
        if (input.isEmpty() || handler(filled).fill(input,EXECUTE)!=amount) return false;
        // The sealed barrel loot table calls tfc:apply_stack_size. An item fill alone omits that step.
        try {
            var block=((BlockItem)filled.getItem()).getBlock();
            Class.forName(TFC+"component.size.IItemSize").getMethod("modifyWeight",ItemStack.class).invoke(block,filled);
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            return false;
        }
        return loaded(filled,amount) && vat.exchange(cargo,filled,-amount);
    }

    static boolean room(ServerLevel level,BlockPos receiver,UUID owner,DairyDestination destination) {
        var vat=vat(level,receiver,owner,destination);
        if (vat==null) return false;
        var sample=DairyTfc.Milk.COW.sample();
        return !sample.isEmpty() && vat.tank().fill(sample.copyWithAmount(FULL),SIMULATE)==FULL;
    }

    private record Emptied(ItemStack container,FluidStack milk) {}

    private static Emptied drain(ItemStack cargo,int amount) {
        if (!loaded(cargo,amount)) return null;
        var copy=cargo.copy();
        var handler=handler(copy);
        var expected=handler.getFluidInTank(0).copy();
        if (!FluidStack.matches(expected,handler.drain(amount,SIMULATE))) return null;
        var milk=handler.drain(amount,EXECUTE);
        return FluidStack.matches(milk,expected) && empty(copy) ? new Emptied(copy,milk) : null;
    }

    static boolean store(ServerLevel level,BlockPos receiver,UUID owner,DairyDestination destination,ItemStack cargo) {
        if (!room(level,receiver,owner,destination)) return false;
        var result=drain(cargo,FULL);
        if (result==null) return false;
        var vat=vat(level,receiver,owner,destination);
        return vat!=null && vat.exchange(cargo,result.container,FULL);
    }

    private static IFluidHandler target(ServerLevel level,BlockPos receiver,int amount) {
        if (!portion(amount) || !level.getServer().isSameThread() || DairyJob.occupied(level,receiver)) return null;
        try {
            var b=CheeseBarrel.physical(level,receiver,false);
            if (b==null || !OAK.equals(BuiltInRegistries.BLOCK.getKey(b.entity().getBlockState().getBlock()))
                    || !b.fluid().isEmpty() || !b.items().getStackInSlot(CheeseBarrel.SLOT).isEmpty()) return null;
            var tank=DairyTfc.tank(b.entity());
            var sample=DairyTfc.Milk.COW.sample();
            return !sample.isEmpty() && tank.getTankCapacity(0)==FULL
                    && tank.fill(sample.copyWithAmount(amount),SIMULATE)==amount ? tank : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            return null;
        }
    }

    static boolean accepts(ServerLevel level,BlockPos receiver,int amount) {
        return target(level,receiver,amount)!=null;
    }

    static boolean pour(ServerLevel level,BlockPos receiver,int amount,ItemStack cargo) {
        var tank=target(level,receiver,amount);
        if (tank==null) return false;
        var result=drain(cargo,amount);
        if (result==null || tank.fill(result.milk.copy(),SIMULATE)!=amount) return false;
        int filled;
        try {
            filled=tank.fill(result.milk.copy(),EXECUTE);
        } finally {
            // A callback may fail after the real TFC tank has changed. Never keep a second copy.
            var actual=tank.getFluidInTank(0);
            if (FluidStack.matches(actual,result.milk)) cargo.applyComponents(result.container.getComponentsPatch());
            else if (!actual.isEmpty() && FluidStack.isSameFluidSameComponents(actual,result.milk))
                handler(cargo).drain(Math.min(actual.getAmount(),amount),EXECUTE);
        }
        return filled==amount && empty(cargo) && FluidStack.matches(result.milk,tank.getFluidInTank(0));
    }
}
