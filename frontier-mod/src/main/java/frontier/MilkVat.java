package frontier;

import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.DairyTfc.PORTION;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** One physical inventory lives at the tap. Sections never own, copy or drop its contents. */
public final class MilkVat extends BlockEntity {
    private UUID owner=LandBook.NONE, identity=LandBook.NONE;
    private FluidStack milk=FluidStack.EMPTY;
    private CompoundTag damaged;
    private final IFluidHandler probe=new Probe();

    public MilkVat(BlockPos pos,BlockState state) {
        super(Frontier.MILK_VAT_BE.get(),pos,state);
    }

    public UUID owner() {return owner;}
    public UUID identity() {return identity;}
    public Set<BlockPos> sections() {return layout().sections();}
    public int capacity() {return layout().capacity();}
    public IFluidHandler tank() {return probe;}

    void placed(ServerPlayer player) {
        if (owner.equals(LandBook.NONE) && milk.isEmpty() && damaged==null) {
            owner=player.getUUID();
            identity=UUID.randomUUID();
            setChanged();
        }
    }

    boolean removable(ServerLevel world,ServerPlayer actor) {
        return damaged==null && milk.isEmpty() && (owner.equals(LandBook.NONE) || owner.equals(actor.getUUID()))
                && !DairyJob.occupied(world,worldPosition) && !MilkRun.occupied(world,worldPosition)
                && !MilkRun.get(world).stands.containsKey(worldPosition);
    }

    private MilkVatLayout layout() {
        if (damaged!=null || owner.equals(LandBook.NONE) || isRemoved() || !(level instanceof ServerLevel world)
                || !world.getServer().isSameThread()) return MilkVatLayout.NONE;
        var here=world.getChunkSource().getChunkNow(worldPosition.getX()>>4,worldPosition.getZ()>>4);
        if (here==null || here.getBlockEntity(worldPosition,LevelChunk.EntityCreationType.CHECK)!=this)
            return MilkVatLayout.NONE;
        var shape=MilkVatLayout.scan(worldPosition,p->{
            if (world.isOutsideBuildHeight(p)) return MilkVatLayout.Part.OTHER;
            var chunk=world.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
            if (chunk==null) return MilkVatLayout.Part.UNLOADED;
            var state=chunk.getBlockState(p);
            if (state.is(Frontier.MILK_VAT.get())) return MilkVatLayout.Part.TAP;
            return state.is(Frontier.MILK_VAT_SECTION.get()) ? MilkVatLayout.Part.SECTION : MilkVatLayout.Part.OTHER;
        });
        return shape.capacity()>=milk.getAmount() ? shape : MilkVatLayout.NONE;
    }

    @Override protected void saveAdditional(CompoundTag tag,HolderLookup.Provider lookup) {
        super.saveAdditional(tag,lookup);
        if (damaged!=null) {
            tag.put("Vat",damaged.copy());
            return;
        }
        var body=new CompoundTag();
        body.putUUID("Owner",owner);
        body.putUUID("Identity",identity);
        body.put("Fluid",milk.saveOptional(lookup));
        tag.put("Vat",body);
    }

    @Override protected void loadAdditional(CompoundTag tag,HolderLookup.Provider lookup) {
        super.loadAdditional(tag,lookup);
        owner=identity=LandBook.NONE;
        milk=FluidStack.EMPTY;
        var body=tag.getCompound("Vat");
        damaged=body.copy();
        if (!body.hasUUID("Owner") || !body.hasUUID("Identity") || !body.contains("Fluid",Tag.TAG_COMPOUND)
                || body.getUUID("Owner").equals(LandBook.NONE)!=body.getUUID("Identity").equals(LandBook.NONE)) return;
        var raw=body.getCompound("Fluid");
        var parsed=FluidStack.parseOptional(lookup,raw);
        if (!raw.equals(parsed.saveOptional(lookup)) || !parsed.isEmpty() && (!valid(parsed)
                || parsed.getAmount()>MilkVatLayout.MAX*MilkVatLayout.UNIT || body.getUUID("Owner").equals(LandBook.NONE))) return;
        owner=body.getUUID("Owner");
        identity=body.getUUID("Identity");
        milk=parsed;
        damaged=null;
    }

    private static boolean valid(FluidStack fluid) {
        if (fluid.isEmpty() || fluid.getAmount()%PORTION!=0 || !fluid.getComponentsPatch().isEmpty()) return false;
        return DairyTfc.Milk.contents(fluid)>=0;
    }

    private boolean accepts(FluidStack fluid) {
        return valid(fluid) && (milk.isEmpty() || FluidStack.isSameFluidSameComponents(milk,fluid));
    }

    /** Commit only a verified one-barrel transition on the same thread that checked the job. */
    boolean exchange(ItemStack cargo,ItemStack next,int delta) {
        if (!(level instanceof ServerLevel world) || !world.getServer().isSameThread() || !MilkCarrier.portion(Math.abs(delta))
                || DairyJob.occupied(world,worldPosition) || capacity()==0) return false;
        FluidStack after;
        if (delta<0) {
            if (!MilkCarrier.empty(cargo) || !MilkCarrier.loaded(next,-delta) || milk.getAmount()<-delta
                    || DairyTfc.Milk.contents(milk)!=DairyTfc.Milk.COW.ordinal()) return false;
            after=milk.getAmount()==-delta?FluidStack.EMPTY:milk.copyWithAmount(milk.getAmount()+delta);
        } else {
            if (delta!=MilkCarrier.FULL || !MilkCarrier.loaded(cargo,delta) || !MilkCarrier.empty(next)) return false;
            var input=cargo.getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0);
            if (!accepts(input) || milk.getAmount()+delta>capacity()) return false;
            after=input.copyWithAmount(milk.getAmount()+delta);
        }
        cargo.applyComponents(next.getComponentsPatch());
        milk=after;
        setChanged();
        return true;
    }

    /** Deliberately never registered as a block capability. Even a direct reference cannot change reserves. */
    private final class Probe implements IFluidHandler {
        public int getTanks() {return 1;}
        public FluidStack getFluidInTank(int i) {return i==0?milk.copy():FluidStack.EMPTY;}
        public int getTankCapacity(int i) {return i==0?capacity():0;}
        public boolean isFluidValid(int i,FluidStack fluid) {return i==0 && accepts(fluid) && capacity()>0;}
        public int fill(FluidStack fluid,FluidAction action) {
            return action==FluidAction.SIMULATE && accepts(fluid) ?
                    Math.min(fluid.getAmount(),Math.max(0,capacity()-milk.getAmount())) : 0;
        }
        public FluidStack drain(int amount,FluidAction action) {return FluidStack.EMPTY;}
        public FluidStack drain(FluidStack fluid,FluidAction action) {return FluidStack.EMPTY;}
    }

    Component inspect() {
        int capacity=capacity();
        if (capacity==0) return Component.translatable("frontier.vat.assembly",milk.getAmount()/PORTION);
        var name=milk.isEmpty()?Component.translatable("frontier.vat.empty"):milk.getHoverName();
        return Component.translatable("frontier.vat.status",name,milk.getAmount()/PORTION,capacity/PORTION);
    }

    boolean use(ServerPlayer actor) {
        if (!(level instanceof ServerLevel world) || !world.getServer().isSameThread() || actor.level()!=world
                || !actor.isAlive() || actor.isSpectator() || !actor.mayBuild()) return false;
        boolean npc=DairyJob.canFillVat(world,actor,worldPosition);
        if (!npc && (!owner.equals(actor.getUUID()) || DairyJob.occupied(world,worldPosition) || MilkRun.occupied(world,worldPosition))) return false;
        int limit=capacity();
        if (limit==0) return false;
        var original=actor.getMainHandItem();
        var copy=original.copy();
        var bucket=copy.getCapability(Capabilities.FluidHandler.ITEM);
        if (bucket==null || bucket.getTanks()!=1) return false;
        var fluid=bucket.getFluidInTank(0).copy();
        boolean pour=!fluid.isEmpty();
        if (!pour && (npc || milk.isEmpty())) return false;
        int species=DairyTfc.Milk.contents(pour?fluid:milk);
        if (species<0) return false;
        var kind=DairyTfc.Milk.choose(species);
        if (!DairyTfc.bucket(copy,pour,kind)) return false;
        FluidStack next;
        if (pour) {
            var pens=DairyPens.get(world);
            var assigned=pens.receiver(worldPosition);
            if (pens.quarantined() || assigned!=null && assigned.milk()!=kind
                    || !accepts(fluid) || milk.getAmount()+PORTION>limit) return false;
            var drained=bucket.drain(PORTION,EXECUTE);
            if (!FluidStack.matches(drained,fluid)) return false;
            next=drained.copyWithAmount(milk.getAmount()+PORTION);
        } else {
            if (bucket.fill(milk.copyWithAmount(PORTION),EXECUTE)!=PORTION) return false;
            next=milk.getAmount()==PORTION?FluidStack.EMPTY:milk.copyWithAmount(milk.getAmount()-PORTION);
        }
        var result=bucket.getContainer();
        if (!DairyTfc.bucket(result,!pour,kind) || actor.getMainHandItem()!=original) return false;
        actor.setItemInHand(InteractionHand.MAIN_HAND,result);
        milk=next;
        setChanged();
        return true;
    }
}
