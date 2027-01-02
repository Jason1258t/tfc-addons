package frontier;

import frontier.FieldAccess.Plot;
import frontier.FieldLedger.Job;
import frontier.FieldLedger.Phase;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/** Repeated harvest uses the living plant. TFC owns the yield, the age change and the dropped fruit. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
final class FieldFruits {
    private FieldFruits() {}
    private static final TagKey<Block> GROUND=TagKey.create(Registries.BLOCK,ResourceLocation.parse("tfc:spreading_fruit_grows_on"));

    private static boolean allowed(ServerLevel l,Plot p,ServerPlayer owner,BlockPos pos,boolean side) {
        var cells=side?List.of(pos.below(),pos):List.of(pos);
        try {
            var land=Territory.get(l);
            var parcel=land.at(p.soil());
            if (parcel==null || !FieldAccess.unclaimed(l,cells.toArray(BlockPos[]::new))) return false;
            for (var cell:cells) {
                var claim=land.at(cell);
                if (!l.isInWorldBounds(cell) || !l.hasChunkAt(cell) || !l.getWorldBorder().isWithinBounds(cell)
                        || !cell.closerThan(p.core(),64) || !land.inside(p.town(),cell)
                        || claim!=null && !claim.id().equals(parcel.id()) || !l.mayInteract(owner,cell)) return false;
            }
            TerritoryGuard.check(l,cells,land.at(pos),null);
            return true;
        } catch (IllegalArgumentException | IllegalStateException unavailable) {return false;}
    }

    static String obstacle(ServerLevel l,Job j,ServerPlayer owner,FieldCrop crop,FieldAccess access) {
        var p=j.plot;
        if (crop==FieldCrop.TOMATO) {
            var top=p.plant().above();
            if (!allowed(l,p,owner,top,false) || !l.isEmptyBlock(top)) return "NO_HEADROOM";
            if (j.phase!=Phase.PLANT && FieldCrop.supportSlot(access.chest(),l.registryAccess())<0) return "NO_SUPPORT";
        } else if (crop==FieldCrop.PUMPKIN) {
            boolean room=false;
            for (var d:Direction.Plane.HORIZONTAL) {
                var side=p.plant().relative(d);
                if (!l.hasChunkAt(side)) return "UNLOADED";
                if (!l.getBlockState(side.below()).is(GROUND) || !l.getBlockState(side).canBeReplaced()) continue;
                // The native stem chooses the direction randomly. Never direct it onto another bed.
                if (!allowed(l,p,owner,side,true) || !l.isEmptyBlock(side)
                        || j.plan.beds.stream().anyMatch(b->b.plot.plant().equals(side))) return "NO_FRUIT_SPACE";
                room=true;
            }
            if (!room) return "NO_FRUIT_SPACE";
        }
        return null;
    }

    private static void use(ServerLevel l,FakePlayer actor,BlockPos pos) {
        actor.gameMode.useItemOn(actor,l,actor.getMainHandItem(),InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(pos),Direction.UP,pos,false));
    }

    static boolean stake(ServerLevel l,Job j,FakePlayer actor) {
        var pos=j.plot.plant();
        if (!l.mayInteract(actor,pos.above()) || !l.isEmptyBlock(pos.above())
                || j.cargo.size()!=1 || !FieldCrop.support(j.cargo.getFirst(),l.registryAccess())) return false;
        actor.setItemInHand(InteractionHand.MAIN_HAND,j.cargo.removeFirst());
        try {use(l,actor,pos);}
        finally {FieldWork.recover(actor,j);}
        if (!j.cargo.isEmpty() || !FieldCrop.tomatoTop(l,pos) || !j.samePlant(l)) return false;
        var be=l.getBlockEntity(pos);
        if (be==null) return false;
        var tag=SownStrip.marker(be);
        if (tag.contains("FrontierTomato")) return false;
        tag.putUUID("FrontierTomato",j.plot.order());
        tag.putLong("FrontierTomatoRoot",pos.asLong());
        be.setComponents(net.minecraft.core.component.DataComponentMap.builder().addAll(be.components())
                .set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                        net.minecraft.world.item.component.CustomData.of(tag)).build());
        be.setChanged();
        return true;
    }

    static String rootLoss(ServerLevel level, Job j) {
        var p = j.plot;
        var pos = p.plant();
        var state = level.getBlockState(pos);
        var id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id.toString().equals("tfc:dead_crop/" + j.crop.id)) return "DEAD";
        if (!id.toString().equals("tfc:crop/" + j.crop.id) || !j.samePlant(level)) return "LOST";
        var marker = SownStrip.marker(level.getBlockEntity(pos));
        boolean owned = j.crop == FieldCrop.PUMPKIN
                ? PumpkinFruit.matches(marker.getCompound("FrontierPumpkinStem"), p, level.dimension().location())
                : tomatoMatches(marker,p);
        return owned ? null : "LOST";
    }

    private static boolean tomatoMatches(CompoundTag marker,Plot p) {
        return marker.hasUUID("FrontierTomato") && marker.getUUID("FrontierTomato").equals(p.order())
                && marker.contains("FrontierTomatoRoot",net.minecraft.nbt.Tag.TAG_LONG)
                && marker.getLong("FrontierTomatoRoot")==p.plant().asLong();
    }

    static void pick(ServerLevel l,Job j,FieldAccess a,ServerPlayer owner) throws ReflectiveOperationException {
        var p=j.plot;
        var pos=p.plant();
        if (!allowed(l,p,owner,pos.above(),false) || !FieldCrop.tomatoTop(l,pos)) {j.status="NO_HEADROOM";return;}
        var plant=l.getBlockEntity(pos);
        if (plant==null) {j.status="CROP_MISSING";return;}
        var marker=SownStrip.marker(plant);
        if (!tomatoMatches(marker,p)) {
            FieldWork.hold(j);
            j.status="CROP_MISSING";
            return;
        }
        if (!j.route.approach(l,j,a.npc(),pos)) return;
        var actor=FieldWork.adapter(l,a,p);
        if (actor==null || !l.mayInteract(actor,pos.above())) {j.status="ACCESS";return;}
        var before=j.crop.stage(l,pos);
        if (before==null || !before.mature() || !j.samePlant(l)) return;
        FieldWork.hold(j);
        try {use(l,actor,pos);}
        finally {FieldWork.recover(actor,j);}
        var after=j.crop.stage(l,pos);
        if (after==null || !j.samePlant(l) || !FieldCrop.tomatoTop(l,pos)) return;
        if (j.cargo.isEmpty() && before.equals(after)) {
            j.phase=Phase.HARVEST;
            j.status="CANCELLED";
            return;
        }
        if (after.growth()>=before.growth() || j.cargo.isEmpty() || !j.cargo.stream().allMatch(j.crop::food)) return;
        j.age=after.age();
        j.food=j.cargo.stream().mapToInt(ItemStack::getCount).sum();
        j.seeds=0;
        j.stamp(a.chest(),Phase.RETURN);
    }

    // DecayingBlock.onRemove uses Helpers.spawnItem directly, outside BlockDropsEvent.
    private record FruitDrop(ServerLevel level,BlockPos pos,CompoundTag expected,List<ItemEntity> spawned) {}
    private static final ThreadLocal<FruitDrop> BREAK=new ThreadLocal<>();

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void onFruit(EntityJoinLevelEvent e) {
        var capture=BREAK.get();
        if (capture!=null && e.getLevel()==capture.level && !e.loadedFromDisk() && !e.isCanceled()
                && e.getEntity() instanceof ItemEntity item && item.blockPosition().equals(capture.pos)
                && capture.expected.equals(item.getItem().saveOptional(capture.level.registryAccess())))
            capture.spawned.add(item);
    }

    static void collect(ServerLevel l,Job j,FieldAccess a,ServerPlayer owner) {
        var p=j.plot;
        var pos=PumpkinFruit.find(l,p);
        if (pos==null) {j.status="WAIT_FRUIT";return;}
        if (pos.getY()!=p.plant().getY() || pos.distManhattan(p.plant())!=1 || !allowed(l,p,owner,pos,true)
                || j.plan.beds.stream().anyMatch(b->b.plot.plant().equals(pos))) {j.status="ACCESS";return;}
        if (j.phase==Phase.GROW) {j.stamp(a.chest(),Phase.HARVEST);return;}
        if (!j.route.approach(l,j,a.npc(),pos)) return;
        var actor=FieldWork.adapter(l,a,p);
        if (actor==null || !l.mayInteract(actor,pos) || BREAK.get()!=null) {j.status="ACCESS";return;}
        var stack=PumpkinFruit.stack(l,pos);
        if (!j.crop.food(stack) || stack.getCount()!=1 || !pos.equals(PumpkinFruit.find(l,p))) return;
        var capture=new FruitDrop(l,pos,(CompoundTag)stack.save(l.registryAccess()),new ArrayList<>());
        FieldWork.hold(j);
        boolean broken;
        BREAK.set(capture);
        try {broken=actor.gameMode.destroyBlock(pos);}
        finally {BREAK.remove();FieldWork.recover(actor,j);}
        if (!broken && capture.spawned.isEmpty() && j.cargo.isEmpty() && pos.equals(PumpkinFruit.find(l,p))) {
            j.phase=Phase.HARVEST;
            j.status="CANCELLED";
            return;
        }
        if (!broken || !l.isEmptyBlock(pos) || !j.samePlant(l) || !j.cargo.isEmpty() || capture.spawned.size()!=1) return;
        var item=capture.spawned.getFirst();
        if (!item.isAlive() || l.getEntity(item.getUUID())!=item || item.distanceToSqr(actor)>9
                || !capture.expected.equals(item.getItem().saveOptional(l.registryAccess()))) return;
        j.drops.add(new FieldLedger.Drop(item.getUUID(),capture.expected));
        j.stamp(a.chest(),Phase.PICKUP);
    }
}
