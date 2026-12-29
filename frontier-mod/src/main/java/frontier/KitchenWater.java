package frontier;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** One wooden TFC bucket in the cook's custody. The only source for EXECUTE is its actual drain. */
record KitchenWater(ItemStack bucket,int potBefore,int start) {
    static final KitchenWater FULL=new KitchenWater(ItemStack.EMPTY,1000,0);
    private static final String HANDLER="net.dries007.tfc.common.component.fluid.FluidContainerHandler";

    private static IFluidHandlerItem handler(ItemStack stack) {
        if (stack.getCount()!=1 || !KitchenTfc.is(stack,"tfc:wooden_bucket") || CourierFood.sealed(stack)) return null;
        var cap=stack.getCapability(Capabilities.FluidHandler.ITEM);
        return cap!=null && cap.getClass().getName().equals(HANDLER) && cap.getTanks()==1 && cap.getContainer()==stack?cap:null;
    }

    private static int amount(IFluidHandler handler) {
        if (handler==null || handler.getTanks()!=1) return -1;
        var fluid=handler.getFluidInTank(0);
        if (fluid.isEmpty()) return 0;
        return fluid.is(Fluids.WATER) && fluid.isComponentsPatchEmpty() && fluid.getAmount()<=handler.getTankCapacity(0)
                ? fluid.getAmount():-1;
    }

    static int volume(BlockEntity pot) { return amount(DairyTfc.tank(pot)); }

    static KitchenWater take(BlockEntity pot,FarmInventory pantry,int size) {
        int before=volume(pot);
        if (before==1000) return FULL;
        if (before<0 || before>1000) throw new IllegalStateException("Проверьте воду в котелке");
        for (int i=0;i<size;i++) {
            var stack=pantry.get(i);
            int total=amount(handler(stack));
            if (total<1000-before) continue;
            var plan=new KitchenWater(stack,before,total);
            if (plan.fits(pot)) return new KitchenWater(pantry.takeGoods(i,1),before,total);
        }
        throw new IllegalArgumentException("Для котелка нужно ещё "+(1000-before)+" мБ пресной воды в деревянном ведре в сундуке кухни");
    }

    boolean carried() { return !bucket.isEmpty(); }
    int dose() { return 1000-potBefore; }

    FluidStack preview() {
        return carried()?handler(bucket).drain(dose(),SIMULATE):FluidStack.EMPTY;
    }

    boolean fits(BlockEntity pot) {
        if (volume(pot)!=potBefore) return false;
        if (!carried()) return true;
        var cap=handler(bucket);
        if (amount(cap)!=start) return false;
        var portion=preview();
        return portion.is(Fluids.WATER) && portion.isComponentsPatchEmpty() && portion.getAmount()==dose()
                && DairyTfc.tank(pot).fill(portion.copy(),SIMULATE)==dose();
    }

    void pour(BlockEntity pot) {
        if (!carried()) return;
        if (!fits(pot)) throw new IllegalStateException("Сверьте ведро и котелок");
        var expected=preview().copy();
        var cap=handler(bucket);
        var actual=cap.drain(dose(),EXECUTE);
        if (!FluidStack.matches(expected,actual) || amount(handler(bucket))!=start-dose()
                || DairyTfc.tank(pot).fill(actual,EXECUTE)!=dose() || volume(pot)!=1000)
            throw new IllegalStateException("Сверьте объём воды в ведре и котелке");
        pot.setChanged();
    }

    void write(CompoundTag row,HolderLookup.Provider lookup) {
        if (!carried()) return;
        var water=new CompoundTag();
        water.put("Bucket",bucket.save(lookup));
        water.putInt("Before",potBefore);
        water.putInt("Start",start);
        row.put("Water",water);
    }

    static KitchenWater read(CompoundTag data,HolderLookup.Provider lookup,KitchenJob.Phase phase) {
        var water=new KitchenWater(FarmInventory.parse(data,"Bucket",lookup),data.getInt("Before"),data.getInt("Start"));
        var cap=handler(water.bucket);
        int now=amount(cap);
        if (cap==null || water.potBefore<0 || water.potBefore>=1000 || water.start<water.dose()
                || water.start>cap.getTankCapacity(0) || now<0 || phase==KitchenJob.Phase.PICKUP
                || phase!=KitchenJob.Phase.HELD && now!=(phase==KitchenJob.Phase.LOAD?water.start:water.start-water.dose()))
            throw new IllegalArgumentException("invalid kitchen water");
        return water;
    }
}
