package frontier;

import java.util.UUID;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.items.IItemHandler;

import static frontier.KitchenTfc.is;

/** Single-order adapter. The caller must authorize the workstation and own the cargo.
 * No synthetic output. Once a loading, lighting or removal call throws, reconcile before retrying. */
public final class KitchenOven {
    private static final String MARK="FrontierPizza", TYPE="com.eerussianguy.firmalife.common.blockentities.";
    public enum Step { CHECK, INSULATE, WAIT, FUEL, TAKE }
    public record Reading(Step step,float fire,float oven,float food,int progress,int burn) {}

    static Step decide(boolean sole,boolean baked,boolean insulated,boolean cached,
                       float threshold,float fuel,int burn,boolean lit,float item) {
        if (!sole || !Float.isFinite(item) || item<0 || burn<0 || lit!=(burn>0)) return Step.CHECK;
        if (baked) return Step.TAKE;
        if (!Float.isFinite(threshold) || threshold<=0 || !Float.isFinite(fuel) || fuel<=0) return Step.CHECK;
        if (insulated!=cached) return Step.WAIT;
        if ((insulated?fuel:fuel/2)<threshold) return Step.INSULATE;
        return lit || item>=threshold ? Step.WAIT : Step.FUEL;
    }

    private final ServerLevel level;
    private final BlockEntity top,bottom;
    private final IItemHandler tray,firebox;
    private final BlockPos pos;
    private final UUID order;
    private final float threshold;
    private final CompoundTag raw;
    private ItemStack observed;
    private boolean closed,served;
    private final int duration;
    private long readyTick=Long.MIN_VALUE;
    private ItemStack finished;
    private CompoundTag result;

    // A replacement in slot zero must not become our order just because it is a baked pizza.
    static boolean transition(long readyTick,long now,int progress,Float temperature,float threshold) {
        return readyTick>=0 && now==readyTick+1 && progress==0
                && (temperature==null || Float.isFinite(temperature) && temperature>=threshold);
    }

    // Firmalife 3.0.14 defines heat for raw pizza only. A finished dish can lack an IHeatView.
    // In that case the last hot raw sample is the witness. The filling must still match exactly.
    static boolean sameFood(CompoundTag raw,CompoundTag result) {
        var food=raw.getCompound("components").getCompound("tfc:food").getCompound("food");
        return !food.isEmpty() && food.equals(result.getCompound("components").getCompound("tfc:food").getCompound("food"));
    }

    public static final class Order {
        private final KitchenOven oven;
        private final ItemStack leftover,knife;
        private final CompoundTag source;
        private Order(KitchenOven oven,KitchenPizza.Batch batch) {
            this.oven=oven;
            leftover=batch.leftover();
            knife=batch.knife();
            source=batch.source();
        }
        public KitchenOven oven() { return oven; }
        public ItemStack knife() { return knife; }
        public CompoundTag source() { return source.copy(); }
        public int remaining() { return leftover.getCount(); }
        public CompoundTag leftoverImage() {
            return leftover.isEmpty()?new CompoundTag():oven.image(leftover);
        }
        /** Consume the previous reserve once. The existing knife stays with its original holder. */
        public Order next(UUID id,ItemStack base,ItemStack sauce) throws ReflectiveOperationException {
            check(oven.served && !oven.order.equals(id) && !leftover.isEmpty());
            var batch=KitchenPizza.reuse(oven.level,base,sauce,leftover,source);
            var next=new KitchenOven(oven.level,oven.pos,id,batch);
            next.load(batch.raw());
            base.shrink(1);
            sauce.shrink(1);
            leftover.setCount(0);
            return new Order(next,batch);
        }
    }

    /** Exact units in the cook's private cargo. No live chest or exposed menu slots. */
    public static Order start(ServerLevel level,BlockPos pos,UUID order,ItemStack base,ItemStack sauce,
                              ItemStack portion,ItemStack knife) throws ReflectiveOperationException {
        var batch=KitchenPizza.assemble(level,base,sauce,portion,knife);
        var oven=new KitchenOven(level,pos,order,batch);
        oven.load(batch.raw());
        base.shrink(1);
        sauce.shrink(1);
        portion.shrink(1);
        knife.shrink(1);
        return new Order(oven,batch);
    }

    private KitchenOven(ServerLevel level,BlockPos pos,UUID order,KitchenPizza.Batch batch) {
        this(level,pos,order,batch.threshold(),batch.duration(),image(level,batch.raw()));
    }

    private KitchenOven(ServerLevel level,BlockPos pos,UUID order,float threshold,int duration,CompoundTag raw) {
        this.level=level;
        this.pos=pos.immutable();
        this.order=java.util.Objects.requireNonNull(order);
        check(Float.isFinite(threshold) && threshold>0 && duration>0 && duration<Integer.MAX_VALUE-1
                && raw.getString("id").equals(KitchenPizza.RAW));
        this.threshold=threshold;
        this.duration=duration;
        this.raw=raw;
        check(loaded());
        top=level.getBlockEntity(pos);
        bottom=level.getBlockEntity(pos.below());
        check(top!=null && bottom!=null && top.getClass().getName().equals(TYPE+"OvenTopBlockEntity")
                && bottom.getClass().getName().equals(TYPE+"OvenBottomBlockEntity"));
        tray=(IItemHandler)DairyTfc.read(top,"getInventory");
        firebox=(IItemHandler)DairyTfc.read(bottom,"getInventory");
        check(tray.getSlots()==4 && firebox.getSlots()==4 && available());
    }

    private static void check(boolean ok) {
        if (!ok) throw new IllegalStateException("Сверьте заказ, печь и продукты");
    }

    private boolean loaded() {
        if (!level.getServer().isSameThread() || !level.getWorldBorder().isWithinBounds(pos)
                || CheeseBarrel.chunk(level,pos)==null) return false;
        for (var dir:Direction.Plane.HORIZONTAL)
            if (CheeseBarrel.chunk(level,pos.relative(dir))==null) return false;
        return true;
    }

    private boolean available() {
        if (closed || !loaded() || top.isRemoved() || bottom.isRemoved() || level.getBlockEntity(pos)!=top
                || level.getBlockEntity(pos.below())!=bottom
                || !(boolean)DairyTfc.read(top.getBlockState().getBlock(),"isCured")
                || !(boolean)DairyTfc.read(bottom.getBlockState().getBlock(),"isCured")) return false;
        for (int i=0;i<4;i++) if (!firebox.getStackInSlot(i).isEmpty()
                || i!=0 && !tray.getStackInSlot(i).isEmpty()) return false;
        return true;
    }

    private CompoundTag image(ItemStack stack) { return image(level,stack); }

    static CompoundTag image(ServerLevel level,ItemStack stack) {
        var tag=(CompoundTag)KitchenReadiness.detached(level,stack).save(level.registryAccess());
        tag.getCompound("components").remove("tfc:heat");
        return tag;
    }

    static KitchenOven begin(ServerLevel level,BlockPos pos,UUID order,KitchenPizza.Batch batch) {
        var oven=new KitchenOven(level,pos,order,batch);
        oven.load(batch.raw());
        return oven;
    }

    CompoundTag snapshot() {
        var tag=new CompoundTag();
        tag.put("Raw",raw.copy());
        tag.putFloat("Threshold",threshold);
        tag.putInt("Duration",duration);
        tag.putLong("ReadyTick",readyTick);
        if (result!=null) tag.put("Observed",result.copy());
        return tag;
    }

    static KitchenOven resume(ServerLevel level,BlockPos pos,UUID order,CompoundTag tag) {
        var oven=new KitchenOven(level,pos,order,tag.getFloat("Threshold"),tag.getInt("Duration"),
                tag.getCompound("Raw").copy());
        check(oven.claimed());
        oven.readyTick=SettlementData.number(tag,"ReadyTick");
        var item=oven.tray.getStackInSlot(0);
        check(item.getCount()==1);
        oven.observed=item;
        if (tag.contains("Observed")) {
            oven.result=tag.getCompound("Observed").copy();
            check(oven.baked(KitchenReadiness.detached(level,item)) && oven.result.equals(oven.image(item)));
            oven.finished=item;
        } else check(oven.raw.equals(oven.image(item)) || level.getGameTime()==oven.readyTick+1
                && oven.baked(KitchenReadiness.detached(level,item)));
        check(tag.equals(oven.snapshot()));
        return oven;
    }

    boolean attached() {
        return !closed && loaded() && !top.isRemoved() && !bottom.isRemoved()
                && level.getBlockEntity(pos)==top && level.getBlockEntity(pos.below())==bottom;
    }

    private boolean claimed() {
        var data=top.getPersistentData();
        return data.hasUUID(MARK) && order.equals(data.getUUID(MARK));
    }

    private void load(ItemStack stack) {
        check(available() && observed==null && !top.getPersistentData().contains(MARK)
                && tray.getStackInSlot(0).isEmpty() && is(stack,KitchenPizza.RAW)
                && image(stack).equals(raw) && KitchenTfc.fresh(KitchenReadiness.detached(level,stack))
                && tray.insertItem(0,stack,true).isEmpty());
        top.getPersistentData().putUUID(MARK,order);
        top.setChanged();
        check(tray.insertItem(0,stack.copy(),false).isEmpty());
        stack.shrink(1);
        observed=tray.getStackInSlot(0);
        check(image(observed).equals(raw));
    }

    private boolean baked(ItemStack sample) {
        if (!is(sample,KitchenPizza.COOKED) || sample.getCount()!=1 || !KitchenTfc.fresh(sample)) return false;
        var traits=image(sample).getCompound("components").getCompound("tfc:food").getList("traits",Tag.TAG_STRING);
        for (int i=0;i<traits.size();i++) if (traits.getString(i).equals("firmalife:oven_baked")) return true;
        return false;
    }

    private static float temperature(ItemStack stack) throws ReflectiveOperationException {
        return (float)Class.forName("net.dries007.tfc.common.component.heat.HeatCapability")
                .getMethod("getTemperature",ItemStack.class).invoke(null,stack);
    }

    boolean needsFuelSample() {
        return bottom.saveCustomOnly(level.registryAccess()).getInt("burnTicks")==0;
    }

    boolean observeTransition() throws ReflectiveOperationException {
        if (finished!=null || !available() || !claimed()) return false;
        int[] ticks=top.saveCustomOnly(level.registryAccess()).getIntArray("cookTicks");
        if (ticks.length!=4) return false;
        if (ticks[0]==duration+1) {
            var item=tray.getStackInSlot(0);
            if (item!=observed || item.getCount()!=1 || !image(item).equals(raw)
                    || !(temperature(KitchenReadiness.detached(level,item))>=threshold)) return false;
            readyTick=level.getGameTime();
            return true;
        }
        if (readyTick>=0 && level.getGameTime()==readyTick+1) {
            inspect(ItemStack.EMPTY);
            return finished!=null;
        }
        return false;
    }

    public Reading inspect(ItemStack log) throws ReflectiveOperationException {
        var blocked=new Reading(Step.CHECK,0,0,0,0,0);
        if (!available() || !claimed() || observed==null) return blocked;
        var actual=tray.getStackInSlot(0);
        if (actual.getCount()!=1) return blocked;
        var sample=KitchenReadiness.detached(level,actual);
        boolean done=baked(sample);
        if (!done && (finished!=null || actual!=observed || !image(sample).equals(raw) || !KitchenTfc.fresh(sample))) return blocked;
        var state=top.getBlockState();
        boolean insulated=(boolean)state.getBlock().getClass()
                .getMethod("isInsulated",LevelAccessor.class,BlockPos.class,BlockState.class)
                .invoke(state.getBlock(),level,pos,state);
        var up=top.saveCustomOnly(level.registryAccess());
        var down=bottom.saveCustomOnly(level.registryAccess());
        int[] progress=up.getIntArray("cookTicks");
        int burn=down.getInt("burnTicks");
        if (progress.length!=4 || down.getInt("airTicks")!=0) return blocked;
        float fuel=down.getFloat("burnTemperature");
        if (!done && burn==0) {
            if (!KitchenTfc.oneLog(log) || !firebox.insertItem(0,log,true).isEmpty()) return blocked;
            var def=Class.forName("net.dries007.tfc.util.data.Fuel").getMethod("get",ItemStack.class).invoke(null,log);
            if (def==null || (int)DairyTfc.read(def,"duration")<=0) return blocked;
            fuel=(float)DairyTfc.read(def,"temperature");
        }
        float item=temperature(sample);
        long tick=level.getGameTime();
        if (done) {
            if (finished==null) {
                boolean heatless=Class.forName("net.dries007.tfc.common.component.heat.HeatCapability")
                        .getMethod("view",ItemStack.class).invoke(null,sample)==null;
                if (!sameFood(raw,image(sample))
                        || !transition(readyTick,tick,progress[0],heatless?null:item,threshold)) return blocked;
                finished=actual;
                result=image(sample);
            }
            if (finished!=actual || !result.equals(image(sample))) return blocked;
        } else if (progress[0]==duration+1 && item>=threshold) {
            readyTick=tick;
        }
        var step=decide(true,done,insulated,up.getBoolean("isInsulated"),threshold,fuel,burn,
                bottom.getBlockState().getValue(BlockStateProperties.LIT),item);
        return new Reading(step,(float)DairyTfc.read(bottom,"getTemperature"),
                (float)DairyTfc.read(top,"getTemperature"),item,progress[0],burn);
    }

    public void fire(ItemStack log) throws ReflectiveOperationException {
        check(inspect(log).step()==Step.FUEL);
        check(firebox.insertItem(0,log.copy(),false).isEmpty());
        log.shrink(1);
        bottom.setChanged();
        check((boolean)bottom.getClass().getMethod("light",BlockState.class).invoke(bottom,bottom.getBlockState()));
    }

    public static final class Dispute extends IllegalStateException {
        private final List<ItemStack> held;
        Dispute(List<ItemStack> held,Throwable cause) {
            super("Сверьте лопату и снятые блюда",cause);
            this.held=List.copyOf(held);
        }
        public List<ItemStack> held() { return held; }
    }

    public ItemStack take(Entity cook,ItemStack peel) throws ReflectiveOperationException {
        check(cook.level()==level && cook.isAlive() && cook.distanceToSqr(Vec3.atCenterOf(pos))<=9
                && is(peel,"firmalife:peel") && peel.getCount()==1);
        var actor=DairyTfc.adapter(level,cook);
        var hit=level.clip(new ClipContext(actor.getEyePosition(),Vec3.atCenterOf(pos),ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE,actor));
        check(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)
                && actor.mayBuild() && level.mayInteract(actor,pos));
        var hand=InteractionHand.MAIN_HAND;
        check(inspect(ItemStack.EMPTY).step()==Step.TAKE);
        var original=peel.copy();
        actor.setItemInHand(hand,peel);
        var expected=image(tray.getStackInSlot(0));
        closed=true;
        boolean used=false;
        Throwable failure=null;
        try {
            used=actor.gameMode.useItemOn(actor,level,peel,hand,hit).consumesAction();
        } catch (RuntimeException | LinkageError e) { failure=e; }
        boolean sameTool=actor.getMainHandItem()==peel && ItemStack.matches(original,peel);
        var goods=CheeseSlice.withdraw(actor.getInventory(),peel);
        if (failure!=null || !used || !sameTool) throw new Dispute(goods,failure);
        try {
            check(goods.size()==1 && image(goods.getFirst()).equals(expected)
                    && level.getBlockEntity(pos)==top && claimed());
            for (int i=0;i<4;i++) check(tray.getStackInSlot(i).isEmpty());
            top.getPersistentData().remove(MARK);
            top.setChanged();
            served=true;
            return goods.getFirst();
        } catch (RuntimeException | LinkageError e) { throw new Dispute(goods,e); }
    }
}
