package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One actual right click. The caller retains the original knife and must hold any disputed output. */
final class CheeseSlice {
    private static final TagKey<Item> KNIFE=TagKey.create(Registries.ITEM,ResourceLocation.parse("c:tools/knife"));
    private static final ResourceLocation GOUDA=ResourceLocation.parse("firmalife:food/gouda");

    static boolean knife(ItemStack stack) {
        return stack!=null && stack.getCount()==1 && stack.is(KNIFE) && !CourierFood.sealed(stack)
                && (!stack.isDamageableItem() || stack.getDamageValue()<stack.getMaxDamage());
    }

    static boolean eligible(CheeseCellar.Stage stage,int remaining) {
        return remaining>=1 && remaining<=4 && stage!=null && remaining==stage.count() && !stage.rack()
                && ("aged".equals(stage.age()) || "vintage".equals(stage.age()));
    }

    private static CheeseCellar.Stage current(BlockEntity be,UUID order) {
        return CheeseCellar.marked(be,order)?CheeseCellar.stage(be.getBlockState()):null;
    }

    static boolean ready(ServerLevel l,BlockPos floor,UUID order,int remaining) {
        return eligible(current(CheeseCellar.counter(l,floor),order),remaining);
    }

    private static long now() {
        try {
            return (long)Class.forName("net.dries007.tfc.common.component.food.FoodCapability")
                    .getMethod("getRoundedCreationDate").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {return -1;}
    }

    static boolean quality(CompoundTag image,String age,long date) {
        var components=image.getCompound("components");
        var food=components.getCompound("tfc:food");
        var traits=food.getList("traits",Tag.TAG_STRING);
        long created=CourierFood.date(image);
        if (components.size()!=1 || food.size()!=2 || traits.size()!=1 || created<0 || created>date) return false;
        String trait=traits.getString(0);
        return (trait.equals("firmalife:aged") || trait.equals("firmalife:vintage"))
                && (age==null || created==date && trait.equals("firmalife:"+age));
    }

    private static boolean portion(ServerLevel l,ItemStack stack,String age,long date) {
        if (stack==null || stack.getCount()!=1 || !GOUDA.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())))
            return false;
        try {
            var sample=KitchenReadiness.detached(l,stack);
            var image=(CompoundTag)sample.save(l.registryAccess());
            return quality(image,age,date) && CourierFood.inspect(sample,CourierFood.date(image))==CourierFood.State.FRESH;
        } catch (RuntimeException | LinkageError incompatible) {return false;}
    }

    static boolean portion(ServerLevel l,ItemStack stack) {
        return portion(l,stack,null,now());
    }

    static final class Dispute extends IllegalStateException {
        private final List<ItemStack> held;
        Dispute(List<ItemStack> held,Throwable cause) {
            super("Сверьте нож, срез и остаток головки в погребе",cause);
            this.held=List.copyOf(held);
        }
        List<ItemStack> held() {return held;}
    }

    static List<ItemStack> withdraw(Container inventory,ItemStack knife) {
        var goods=new ArrayList<ItemStack>();
        for (int i=0;i<inventory.getContainerSize();i++) {
            var taken=inventory.removeItemNoUpdate(i);
            if (!taken.isEmpty() && taken!=knife) goods.add(taken);
        }
        return goods;
    }

    /** EMPTY is safe to retry. Once a disputed click is made, the caller must reconcile before another cut. */
    static ItemStack cut(ServerLevel l,BlockPos floor,UUID worker,UUID order,int remaining,ItemStack knife) {
        var counter=CheeseCellar.counter(l,floor);
        var before=current(counter,order);
        if (!eligible(before,remaining) || !knife(knife) || worker==null || !(l.getEntity(worker) instanceof Mob npc)
                || !npc.isAlive() || !npc.onGround()) return ItemStack.EMPTY;
        var pos=floor.above();
        if (npc.distanceToSqr(Vec3.atBottomCenterOf(pos))>9 || !l.getWorldBorder().isWithinBounds(pos)) return ItemStack.EMPTY;
        var actor=DairyTfc.adapter(l,npc);
        if (!actor.mayBuild() || !l.mayInteract(actor,pos)) return ItemStack.EMPTY;
        // The last quarter occupies x,z = 8..14 pixels. Its interior lies inside all four shapes.
        var aim=Vec3.atLowerCornerOf(pos).add(.6875,.4,.6875);
        var hit=l.clip(new ClipContext(actor.getEyePosition(),aim,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,actor));
        if (hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) return ItemStack.EMPTY;
        long date=now();
        if (date<0) return ItemStack.EMPTY;
        var original=knife.copy();
        var hand=InteractionHand.MAIN_HAND;
        actor.setItemInHand(hand,knife);
        boolean consumed=false;
        Throwable failure=null;
        try {
            consumed=actor.gameMode.useItemOn(actor,l,knife,hand,hit).consumesAction();
        } catch (RuntimeException | LinkageError e) {failure=e;}
        boolean sameTool=actor.getMainHandItem()==knife && ItemStack.matches(knife,original);
        var goods=withdraw(actor.getInventory(),knife);
        if (failure!=null || !sameTool) throw new Dispute(goods,failure);
        try {
            var next=CheeseCellar.counter(l,floor);
            var after=current(next,order);
            if (!consumed && goods.isEmpty() && next==counter && before.equals(after)) return ItemStack.EMPTY;
            boolean removed=remaining==1 && CheeseBarrel.chunk(l,pos)!=null && l.isEmptyBlock(pos) && l.getBlockEntity(pos)==null;
            boolean reduced=remaining>1 && next==counter && eligible(after,remaining-1) && before.age().equals(after.age());
            if (consumed && (removed || reduced) && goods.size()==1 && portion(l,goods.getFirst(),before.age(),date))
                return goods.getFirst();
        } catch (RuntimeException | LinkageError e) {throw new Dispute(goods,e);}
        throw new Dispute(goods,null);
    }
}
