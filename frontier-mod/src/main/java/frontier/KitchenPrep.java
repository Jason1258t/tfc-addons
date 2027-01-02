package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

/** One authorized workstation, one private set of three ingredients and one real container.
 * The cook must retain custody on a disputed transfer. Only the appliance creates food. */
public final class KitchenPrep {
    private static final String MARK="FrontierPizzaPrep";
    public enum Part {
        BASE("mixing_bowl/food/pizza_dough","pizza_dough",0),
        SAUCE("pot/food/tomato_sauce_5","tomato_sauce",4);
        final ResourceLocation recipe;
        final String result;
        final int first;
        Part(String id,String food,int first) {
            recipe=ResourceLocation.parse("firmalife:"+id);
            result="firmalife:food/"+food;
            this.first=first;
        }
    }

    public enum Step { CHECK, WAIT, ADD_LOG, LIGHT, READY }

    static int dose(int current) {
        if (current<0 || current>1000) throw new IllegalArgumentException("Проверьте объём жидкости");
        return Math.max(0,100-current);
    }

    static boolean output(Part part,int units,int before,int after) {
        return units==(part==Part.BASE?4:3) && before>=100 && before<=1000 && before-100==after;
    }

    static boolean busy(BlockEntity pot) { return pot.getPersistentData().contains(MARK); }

    private final ServerLevel level;
    private final BlockEntity device;
    private final Part part;
    private final UUID order;
    private final IItemHandler items;
    private final IFluidHandler tank;
    private final List<CompoundTag> inputs=new ArrayList<>(3);
    private final List<ItemStack> held=new ArrayList<>();
    private int volume;
    private FluidStack liquid;
    private int lastFuel=-1;
    private boolean closed;

    private KitchenPrep(ServerLevel level,BlockEntity device,Part part,UUID order,boolean resume) {
        this.level=level;
        this.device=device;
        this.part=part;
        this.order=order;
        String type=part==Part.BASE?"com.eerussianguy.firmalife.common.blockentities.MixingBowlBlockEntity"
                :"net.dries007.tfc.common.blockentities.PotBlockEntity";
        check(device!=null && type.equals(device.getClass().getName()) && order!=null && (resume ? current() : !busy(device)));
        items=(IItemHandler)DairyTfc.read(device,"getInventory");
        tank=(IFluidHandler)items;
        check(items.getSlots()==part.first+5 && tank.getTanks()==1);
    }

    private static void check(boolean ok) {
        if (!ok) throw new IllegalStateException("Сверьте заказ, посуду и закладку");
    }

    @SuppressWarnings({"rawtypes","unchecked"})
    private boolean selected(Object inventory) {
        var recipe=level.getRecipeManager().byKey(part.recipe).orElseThrow();
        return inventory instanceof RecipeInput input && recipe.equals(level.getRecipeManager()
                .getRecipeFor((RecipeType)recipe.value().getType(),input,level).orElse(null));
    }

    private boolean preview(List<ItemStack> food) {
        var copy=device.getType().create(device.getBlockPos(),device.getBlockState());
        if (copy==null || copy==device || copy.hasLevel()) return false;
        var inv=DairyTfc.read(copy,"getInventory");
        if (inv==items || !(inv instanceof IFluidHandler fluids)
                || !(DairyTfc.read(inv,"getItemHandler") instanceof ItemStackHandler handler)
                || fluids.fill(liquid.copy(),EXECUTE)!=volume) return false;
        var image=new ItemStackHandler(items.getSlots());
        for (int i=0;i<3;i++) image.setStackInSlot(part.first+i,food.get(i));
        handler.deserializeNBT(level.registryAccess(),image.serializeNBT(level.registryAccess()));
        return selected(inv);
    }

    /** Source is the cook's actual fluid container. If the appliance holds enough, leave it untouched. */
    public static KitchenPrep start(ServerLevel level,BlockPos at,Entity cook,Part part,UUID order,
                                    List<ItemStack> cargo,ItemStack container) throws ReflectiveOperationException {
        check(level.getServer().isSameThread() && CheeseBarrel.chunk(level,at)!=null
                && level.getWorldBorder().isWithinBounds(at) && cook.level()==level && cook.isAlive()
                && cook.distanceToSqr(at.getCenter())<=9 && !KitchenJob.soupActive(level,cook.getUUID(),at));
        var actor=DairyTfc.adapter(level,cook);
        check(actor.mayBuild() && level.mayInteract(actor,at));
        var job=new KitchenPrep(level,level.getBlockEntity(at),part,order,false);
        job.load(actor,cargo,container);
        return job;
    }

    private void load(Player actor,List<ItemStack> cargo,ItemStack container) throws ReflectiveOperationException {
        check(cargo.size()==3);
        if (part==Part.BASE) {
            var spoon=(BooleanProperty)device.getBlockState().getBlock().getClass().getField("SPOON").get(null);
            check(device.getBlockState().getValue(spoon) && !(boolean)DairyTfc.read(device,"isMixing"));
        } else {
            check(KitchenTfc.ready(device,true) && !level.isRainingAt(device.getBlockPos()));
        }
        for (int i=part.first;i<items.getSlots();i++) check(items.getStackInSlot(i).isEmpty());
        var food=new ArrayList<ItemStack>();
        for (int i=0;i<3;i++) {
            var stack=cargo.get(i);
            check(stack.getCount()==1 && !CourierFood.sealed(stack) && !stack.hasCraftingRemainingItem());
            var sample=KitchenReadiness.detached(level,stack);
            if (i==0 || i==2 && part==Part.SAUCE) check(KitchenTfc.fresh(sample));
            check(items.insertItem(part.first+i,sample,true).isEmpty());
            inputs.add((CompoundTag)sample.save(level.registryAccess()));
            food.add(sample);
        }
        var existing=tank.getFluidInTank(0).copy();
        int need=dose(existing.getAmount());
        var source=need==0?null:container.getCapability(Capabilities.FluidHandler.ITEM);
        liquid=existing;
        if (need>0) {
            check(source!=null && container.getCount()==1 && !CourierFood.sealed(container)
                    && source.getContainer()==container && source.getTanks()==1);
            liquid=source.drain(need,SIMULATE).copy();
            check(liquid.getAmount()==need && tank.fill(liquid.copy(),SIMULATE)==need);
            liquid.setAmount(100);
        }
        volume=liquid.getAmount();
        check(liquid.isComponentsPatchEmpty() && (part==Part.BASE || liquid.is(Fluids.WATER)) && preview(food));
        device.getPersistentData().putUUID(MARK,order);
        device.setChanged();
        if (need>0) {
            int before=source.getFluidInTank(0).getAmount();
            var actual=source.drain(need,EXECUTE);
            check(actual.getAmount()==need && source.getContainer()==container
                    && source.getFluidInTank(0).getAmount()==before-need && tank.fill(actual,EXECUTE)==need);
        }
        check(FluidStack.matches(liquid,tank.getFluidInTank(0)));
        for (int i=0;i<3;i++) {
            var stack=cargo.get(i);
            check(items.insertItem(part.first+i,stack.copy(),false).isEmpty());
            stack.shrink(1);
        }
        device.setChanged();
        check(selected(items));
        if (part==Part.BASE) check((boolean)device.getClass().getMethod("startMixing",Player.class).invoke(device,actor));
    }

    CompoundTag snapshot() {
        var tag=new CompoundTag();
        tag.putString("Part",part.name());
        tag.putInt("Volume",volume);
        tag.putInt("LastFuel",lastFuel);
        tag.putString("Fluid",net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(liquid.getFluid()).toString());
        var list=new net.minecraft.nbt.ListTag();
        inputs.forEach(n->list.add(n.copy()));
        tag.put("Inputs",list);
        return tag;
    }

    // Only resume a marked batch. Never refill the device or infer an output from the snapshot.
    static KitchenPrep resume(ServerLevel level,BlockPos at,Part part,UUID order,CompoundTag tag) {
        var job=new KitchenPrep(level,level.getBlockEntity(at),part,order,true);
        job.volume=tag.getInt("Volume");
        job.lastFuel=tag.getInt("LastFuel");
        check(job.volume>=100 && job.volume<=1000 && job.lastFuel>=-1);
        var fluid=net.minecraft.core.registries.BuiltInRegistries.FLUID.getOptional(
                ResourceLocation.parse(tag.getString("Fluid"))).orElseThrow();
        job.liquid=new FluidStack(fluid,job.volume);
        for (var n:SettlementData.rows(tag,"Inputs",3)) job.inputs.add(((CompoundTag)n).copy());
        check(job.inputs.size()==3 && tag.equals(job.snapshot()));
        return job;
    }

    private boolean current() {
        var at=device.getBlockPos();
        var data=device.getPersistentData();
        return !closed && level.getServer().isSameThread() && CheeseBarrel.chunk(level,at)!=null
                && !device.isRemoved() && level.getBlockEntity(at)==device
                && data.hasUUID(MARK) && data.getUUID(MARK).equals(order);
    }

    private boolean products() {
        int count=0;
        for (int i=part.first;i<items.getSlots();i++) {
            var item=items.getStackInSlot(i);
            if (item.isEmpty()) continue;
            if (item.getCount()!=1 || !KitchenTfc.is(item,part.result)) return false;
            var copy=KitchenReadiness.detached(level,item);
            if (!KitchenPizza.usable(level,copy)) return false;
            if (!ItemStack.matches(copy,items.extractItem(i,1,true))) return false;
            count++;
        }
        var left=tank.getFluidInTank(0);
        return output(part,count,volume,left.getAmount())
                && (left.isEmpty() || FluidStack.isSameFluidSameComponents(liquid,left));
    }

    public Step inspect() {
        if (!current()) return Step.CHECK;
        boolean bowl=part==Part.BASE;
        if (!bowl && DairyTfc.read(device,"getOutput")!=null) return Step.CHECK;
        if (products()) return Step.READY;
        if (!FluidStack.matches(liquid,tank.getFluidInTank(0))) return Step.CHECK;
        for (int i=0;i<5;i++) {
            var stack=items.getStackInSlot(part.first+i);
            if (i>=3) {
                if (!stack.isEmpty()) return Step.CHECK;
            } else if (stack.isEmpty() || !inputs.get(i).equals(KitchenReadiness.detached(level,stack).save(level.registryAccess())))
                return Step.CHECK;
        }
        if (!selected(items)) return Step.CHECK;
        if (bowl) return (boolean)DairyTfc.read(device,"isMixing")?Step.WAIT:Step.CHECK;
        if (level.isRainingAt(device.getBlockPos())) return Step.CHECK;
        if (KitchenTfc.lit(device)) return Step.WAIT;
        if (KitchenTfc.queued(device)) {
            for (int i=1;i<4;i++) if (!items.getStackInSlot(i).isEmpty()) return Step.WAIT;
            return fuel(items.getStackInSlot(0))?Step.LIGHT:Step.CHECK;
        }
        if ((boolean)DairyTfc.read(device,"isBoiling")) return Step.WAIT;
        return KitchenTfc.boil(device)>lastFuel?Step.ADD_LOG:Step.CHECK;
    }

    private boolean fuel(ItemStack log) {
        return KitchenTfc.oneLog(log) && level.getRecipeManager().byKey(part.recipe)
                .map(holder->KitchenTfc.heats(holder.value(),log)).orElse(false);
    }

    public void addLog(ItemStack log) {
        check(inspect()==Step.ADD_LOG && fuel(log) && items.isItemValid(3,log)
                && items.insertItem(3,log.copy(),true).isEmpty());
        lastFuel=KitchenTfc.boil(device);
        KitchenTfc.addSpare(device,log);
        log.shrink(1);
    }

    public void light() { check(inspect()==Step.LIGHT && KitchenTfc.ignite(device)); }

    /** A partial transfer stays in custody. Never reconstruct any output from the recipe preview. */
    public List<ItemStack> collect() {
        check(inspect()==Step.READY);
        closed=true;
        for (int i=part.first;i<items.getSlots();i++) {
            var next=items.getStackInSlot(i);
            if (next.isEmpty()) continue;
            var expected=next.save(level.registryAccess());
            var got=items.extractItem(i,1,false);
            if (!got.isEmpty()) held.add(got);
            check(items.getStackInSlot(i).isEmpty() && expected.equals(got.save(level.registryAccess())));
        }
        check(output(part,held.size(),volume,tank.getFluidInTank(0).getAmount()));
        device.getPersistentData().remove(MARK);
        device.setChanged();
        var result=List.copyOf(held);
        held.clear();
        return result;
    }

    public List<ItemStack> disputed() { return List.copyOf(held); }
}
