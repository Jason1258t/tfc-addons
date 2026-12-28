package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/**
 * Finite water held by one field node. Authorize the adjacent source before both operations.
 * The owning block entity must persist this buffer and mark itself dirty after a transfer or spend.
 */
public final class IrrigationIntake {
    private static final ResourceLocation RIVER=ResourceLocation.parse("tfc:river_water");
    private static final TagKey<Fluid> HYDRATING=TagKey.create(Registries.FLUID,ResourceLocation.parse("tfc:hydrating"));

    private final int capacity;
    private FluidStack stored=FluidStack.EMPTY;
    private boolean busy;

    public IrrigationIntake(int capacityMb) {
        if (capacityMb<=0) throw new IllegalArgumentException("capacity");
        capacity=capacityMb;
    }

    public int capacity() { return capacity; }
    public int amount() { return stored.getAmount(); }
    public String fluid() {
        return stored.isEmpty() ? "" : BuiltInRegistries.FLUID.getKey(stored.getFluid()).toString();
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        return (CompoundTag)stored.saveOptional(registries);
    }

    public void load(HolderLookup.Provider registries,CompoundTag tag) {
        if (busy) throw new IllegalStateException("Irrigation intake in use");
        var value=FluidStack.parseOptional(registries,tag);
        stored=plain(value) && value.getAmount()<=capacity && tag.equals(value.saveOptional(registries))
                ? value : FluidStack.EMPTY;
    }

    /** Spend a complete dose or leave a partial reserve intact. */
    public boolean spend(int exactMb) {
        if (busy || exactMb<=0 || exactMb>amount() || !stored.is(HYDRATING)) return false;
        stored=exactMb==amount() ? FluidStack.EMPTY : stored.copyWithAmount(amount()-exactMb);
        return true;
    }

    public int simulate(ServerLevel level,BlockPos node,Direction towardTank,int limitMb) {
        return transfer(level,node,towardTank,limitMb,false);
    }

    /** Always simulate again, even if a preview just succeeded. Only the actual drain earns credit. */
    public int receive(ServerLevel level,BlockPos node,Direction towardTank,int limitMb) {
        return transfer(level,node,towardTank,limitMb,true);
    }

    private int transfer(ServerLevel level,BlockPos node,Direction towardTank,int limitMb,boolean execute) {
        int room=Math.min(limitMb,capacity-amount());
        if (room<=0 || level==null || !level.getServer().isSameThread() || busy || towardTank==null
                || node==null || !level.isInWorldBounds(node) || !level.getWorldBorder().isWithinBounds(node)) return 0;
        var chunk=level.getChunkSource().getChunkNow(node.getX()>>4,node.getZ()>>4);
        if (chunk==null || !chunk.getFullStatus().isOrAfter(FullChunkStatus.FULL)) return 0;
        busy=true;
        try {
            var source=node.relative(towardTank);
            var part=StorageController.loaded(level,source);
            if (part==null) return 0;
            // Do not probe a generic capability (creative tank, hose pulley, controller, etc.).
            if (part.id().equals("create:fluid_tank")) {
                if (StorageController.at(level,source).isEmpty()) return 0;
            } else if (StorageController.port(level,source).isEmpty()
                    || StorageController.linked(level,source).isEmpty()) return 0;
            var be=part.entity();
            var handler=level.getCapability(Capabilities.FluidHandler.BLOCK,source,
                    be.getBlockState(),be,towardTank.getOpposite());
            if (handler==null) return 0;
            var offer=preview(handler,room);
            if (!execute || offer.isEmpty()) return offer.getAmount();
            var actual=handler.drain(offer.copy(),EXECUTE);
            if (actual.isEmpty()) return 0;
            if (actual.getAmount()>offer.getAmount() || !FluidStack.isSameFluidSameComponents(actual,offer))
                throw new IllegalStateException("Tank violated typed drain contract at "+source);
            stored=actual.copyWithAmount(amount()+actual.getAmount());
            return actual.getAmount();
        } finally {
            busy=false;
        }
    }

    private FluidStack preview(IFluidHandler handler,int room) {
        if (!stored.isEmpty()) return probe(handler,stored.copyWithAmount(room));
        var water=probe(handler,new FluidStack(Fluids.WATER,room));
        if (!water.isEmpty()) return water;
        return BuiltInRegistries.FLUID.getOptional(RIVER)
                .map(river->probe(handler,new FluidStack(river,room))).orElse(FluidStack.EMPTY);
    }

    private static FluidStack probe(IFluidHandler handler,FluidStack request) {
        if (!request.is(HYDRATING)) return FluidStack.EMPTY;
        var result=handler.drain(request.copy(),SIMULATE);
        return plain(result) && result.getAmount()<=request.getAmount()
                && FluidStack.isSameFluidSameComponents(request,result) ? result.copy() : FluidStack.EMPTY;
    }

    private static boolean plain(FluidStack stack) {
        return !stack.isEmpty() && stack.isComponentsPatchEmpty() && (stack.is(Fluids.WATER)
                || RIVER.equals(BuiltInRegistries.FLUID.getKey(stack.getFluid())));
    }
}
