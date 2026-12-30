package frontier;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Floor denotes the support. Firmalife owns the block above it and its actual ageing clock. */
final class CheeseCellar {
    private static final ResourceLocation GOUDA=ResourceLocation.parse("firmalife:gouda_wheel");
    private static final String COUNTER="com.eerussianguy.firmalife.common.blockentities.FLTickCounterBlockEntity";
    static final String MARK="FrontierCellarOrder";

    static boolean plain(ItemStack wheel) {
        return wheel!=null && wheel.getCount()==1 && wheel.getComponentsPatch().isEmpty()
                && GOUDA.equals(BuiltInRegistries.ITEM.getKey(wheel.getItem()))
                && wheel.getItem() instanceof BlockItem item && GOUDA.equals(BuiltInRegistries.BLOCK.getKey(item.getBlock()));
    }

    private static boolean loaded(ServerLevel l,BlockPos floor) {
        return l!=null && floor!=null && l.getServer().isSameThread() && l.isInWorldBounds(floor)
                && l.isInWorldBounds(floor.above()) && CheeseBarrel.chunk(l,floor)!=null;
    }

    static boolean ready(ServerLevel l,BlockPos floor,ItemStack wheel) {
        return ready(l,floor,wheel,null);
    }

    // Only the route search can ignore its own carrier. Placement still checks every entity.
    static boolean ready(ServerLevel l,BlockPos floor,ItemStack wheel,net.minecraft.world.entity.Entity carrier) {
        if (!loaded(l,floor) || !plain(wheel) || !l.getWorldBorder().isWithinBounds(floor)) return false;
        var pos=floor.above();
        var support=l.getBlockState(floor);
        var state=((BlockItem)wheel.getItem()).getBlock().defaultBlockState();
        return !support.hasBlockEntity() && !support.canBeReplaced() && support.getFluidState().isEmpty()
                && support.isFaceSturdy(l,floor,Direction.UP) && l.isEmptyBlock(pos)
                && l.getBlockEntity(pos)==null && state.canSurvive(l,pos)
                && clear(l,state,pos,carrier);
    }

    private static boolean clear(ServerLevel l,BlockState state,BlockPos pos,net.minecraft.world.entity.Entity carrier) {
        if (carrier==null) return l.isUnobstructed(state,pos,CollisionContext.empty());
        var shape=state.getCollisionShape(l,pos,CollisionContext.empty());
        return shape.isEmpty() || l.isUnobstructed(carrier,shape.move(pos.getX(),pos.getY(),pos.getZ()));
    }

    /** Refusal leaves the wheel with the caller. A disputed event must be held, never retried blindly. */
    static boolean place(ServerLevel l,BlockPos floor,ItemStack wheel,UUID worker,UUID order) {
        if (!ready(l,floor,wheel) || order==null || LandBook.NONE.equals(order) || worker==null
                || !(l.getEntity(worker) instanceof Mob npc) || !npc.isAlive() || !npc.onGround()) return false;
        var pos=floor.above();
        var aim=Vec3.atBottomCenterOf(pos);
        if (npc.distanceToSqr(aim)>9) return false;
        var actor=DairyTfc.adapter(l,npc);
        if (!actor.mayBuild() || !l.mayInteract(actor,floor) || !l.mayInteract(actor,pos)) return false;
        var hit=l.clip(new ClipContext(actor.getEyePosition(),aim.add(0,-0.01,0),
                ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,actor));
        if (hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(floor) || hit.getDirection()!=Direction.UP)
            return false;
        var hand=InteractionHand.MAIN_HAND;
        actor.setItemInHand(hand,wheel);
        try {
            var result=actor.gameMode.useItemOn(actor,l,wheel,hand,hit);
            if (!result.consumesAction() && actor.getMainHandItem()==wheel && plain(wheel) && l.isEmptyBlock(pos))
                return false;
            if (!result.consumesAction() || !wheel.isEmpty() || !actor.getInventory().isEmpty())
                throw new IllegalStateException("Сверьте расход головки при установке в погребе");
        } finally {
            actor.setItemInHand(hand,ItemStack.EMPTY);
        }
        var be=counter(l,floor);
        var stage=be==null?null:stage(be.getBlockState());
        if (stage==null || !stage.whole() || !stage.age.equals("fresh") || SownStrip.marker(be).contains(MARK))
            throw new IllegalStateException("Сверьте установленную головку в погребе");
        CheeseJob.stamp(be,MARK,order);
        if (!intact(l,floor,order)) throw new IllegalStateException("Не удалось подтвердить метку головки");
        return true;
    }

    static BlockEntity counter(ServerLevel l,BlockPos floor) {
        if (!loaded(l,floor)) return null;
        var pos=floor.above();
        var chunk=CheeseBarrel.chunk(l,pos);
        var be=chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
        return be!=null && !be.isRemoved() && be.getLevel()==l && be.getBlockPos().equals(pos)
                && be.getBlockState()==chunk.getBlockState(pos) && be.getClass().getName().equals(COUNTER) ? be : null;
    }

    static boolean marked(BlockEntity be,UUID order) {
        if (be==null || order==null || LandBook.NONE.equals(order)) return false;
        var tag=SownStrip.marker(be);
        return tag.hasUUID(MARK) && order.equals(tag.getUUID(MARK));
    }

    static boolean intact(ServerLevel l,BlockPos floor,UUID order) {
        var be=counter(l,floor);
        var stage=marked(be,order)?stage(be.getBlockState()):null;
        return stage!=null && stage.whole();
    }

    static String status(ServerLevel l,BlockPos floor,UUID order) {
        if (!loaded(l,floor)) return "Погреб не загружен";
        var be=counter(l,floor);
        var stage=marked(be,order)?stage(be.getBlockState()):null;
        if (stage==null) return "Головка этого заказа не найдена";
        long ticks;
        try { ticks=(long)DairyTfc.read(be,"getTicksSinceUpdate"); }
        catch (RuntimeException e) { ticks=-1; }
        return stage.describe(ticks,stage.whole() && !stage.age.equals("vintage")?days(stage.age):0);
    }

    // Read the active server config. Missing timing data must not fabricate a deadline.
    private static int days(String age) {
        try {
            var server=Class.forName("com.eerussianguy.firmalife.config.FLConfig").getField("SERVER").get(null);
            var field=server.getClass().getField(age.equals("fresh")?"cheeseAgedDays":"cheeseVintageDays");
            return (int)((Supplier<?>)field.get(server)).get();
        } catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    static Stage stage(BlockState state) {
        if (!GOUDA.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()))) return null;
        Integer count=null;
        Boolean aging=null,rack=null;
        String age=null;
        for (var entry:state.getValues().entrySet()) {
            var v=entry.getValue();
            switch (entry.getKey().getName()) {
                case "count" -> {if (v instanceof Integer n) count=n;}
                case "age" -> {if (v instanceof StringRepresentable a) age=a.getSerializedName();}
                case "aging" -> {if (v instanceof Boolean b) aging=b;}
                case "rack" -> {if (v instanceof Boolean b) rack=b;}
            }
        }
        if (count==null || count<1 || count>4 || aging==null || rack==null
                || !("fresh".equals(age) || "aged".equals(age) || "vintage".equals(age))) return null;
        return new Stage(count,age,aging,rack);
    }

    record Stage(int count,String age,boolean aging,boolean rack) {
        boolean whole() {return count==4 && !rack;}
        String describe(long ticks,int days) {
            var name=switch (age) {
                case "fresh" -> "Свежая";
                case "aged" -> "Выдержанная";
                default -> "Винтажная";
            };
            var text=name+" гауда · порций "+count+" из 4";
            if (count<4) return text+" · после среза больше не зреет";
            if (rack) return text+" · снимите стойку";
            if (age.equals("vintage")) return text+" · выдержка завершена";
            if (!aging) return text+" · нет сигнала погреба, время может сброситься";
            if (ticks<0) return text+" · зреет, счётчик недоступен";
            text+=" · зреет · тиков TFC на стадии "+ticks;
            if (days<1) return text;
            long left=(days+1L)*24000L-ticks; // Firmalife compares whole elapsed days strictly greater than the setting.
            return text+(left>0?" · до смены стадии не менее "+left:" · ждём случайного тика");
        }
    }
}
