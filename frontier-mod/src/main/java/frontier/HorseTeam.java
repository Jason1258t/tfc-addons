package frontier;

import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Shared reservation for a TFCAstikor drill or supply cart. The caller authorizes the route and cargo. */
public final class HorseTeam {
    private static final String KEY = "FrontierHorseTeam";
    private HorseTeam() {}

    private static boolean live(AbstractHorse h, Entity c) {
        return h != null && c != null && h.level() instanceof ServerLevel l && l.getServer().isSameThread()
                && c.level() == l && h.isAlive() && c.isAlive()
                && l.getEntity(h.getUUID()) == h && l.getEntity(c.getUUID()) == c;
    }

    private static CompoundTag marker(UUID order, UUID owner, UUID partner, BlockPos hitch) {
        var tag = new CompoundTag();
        tag.putUUID("Order",order);
        tag.putUUID("Owner",owner);
        tag.putUUID("Partner",partner);
        tag.putLong("Hitch",hitch.asLong());
        return tag;
    }

    public static boolean owned(UUID order, AbstractHorse h, Entity c) {
        if (!live(h,c)) return false;
        var a = h.getPersistentData().getCompound(KEY);
        var b = c.getPersistentData().getCompound(KEY);
        if (!a.hasUUID("Owner") || !a.contains("Hitch",4)) return false;
        var owner = a.getUUID("Owner");
        var hitch = BlockPos.of(a.getLong("Hitch"));
        return a.equals(marker(order,owner,c.getUUID(),hitch)) && b.equals(marker(order,owner,h.getUUID(),hitch));
    }

    private static Object drawn(AbstractHorse h) throws ReflectiveOperationException {
        var type = Class.forName("com.jusipat.astikorcartsredux.util.NiftyWorld");
        var instance = type.getMethod("get", Level.class).invoke(null,h.level());
        return ((Optional<?>)type.getMethod("getDrawn",Entity.class).invoke(instance,h)).orElse(null);
    }

    private static Entity pulling(Entity c) throws ReflectiveOperationException {
        return (Entity)c.getClass().getMethod("getPulling").invoke(c);
    }

    private static void hitch(Entity c, Entity h) throws ReflectiveOperationException {
        c.getClass().getMethod("setPulling",Entity.class).invoke(c,h);
    }

    public static boolean attached(AbstractHorse h, Entity c) {
        try {
            return live(h,c) && pulling(c) == h && drawn(h) == c;
        } catch (ReflectiveOperationException | LinkageError failure) { return false; }
    }

    private static boolean ready(AbstractHorse h, Entity c) {
        return !h.isBaby() && h.isTamed() && h.isSaddleable() && !h.isLeashed() && !h.isPassenger()
                && !h.isVehicle() && !c.isPassenger() && !c.isVehicle() && !h.isInWaterOrBubble() && !h.isOnFire();
    }

    private static boolean eligible(ServerPlayer owner, AbstractHorse h, Entity c, BlockPos hitch) {
        if (!live(h,c) || owner == null || owner.level()!=h.level() || !owner.isAlive() || !owner.mayBuild()
                || owner.isSpectator() || !ready(h,c) || h.getOwnerUUID()!=null && !owner.getUUID().equals(h.getOwnerUUID())
                || h.distanceToSqr(Vec3.atBottomCenterOf(hitch))>.81 || h.distanceToSqr(c)<1.69 || h.distanceToSqr(c)>7.29)
            return false;
        var kind = BuiltInRegistries.ENTITY_TYPE.getKey(c.getType());
        if (!BuiltInRegistries.ENTITY_TYPE.getKey(h.getType()).toString().equals("tfc:horse")
                || !kind.getNamespace().equals("tfcastikorcarts")
                || !(kind.getPath().startsWith("supply_cart/") || kind.getPath().startsWith("seed_drill/"))) return false;
        return true;
    }

    /** Preview a new reservation. Never hitch or release a pair while reviewing a quote. */
    static boolean canClaim(ServerPlayer owner, AbstractHorse h, Entity c, BlockPos hitch) {
        if (!eligible(owner,h,c,hitch) || h.getPersistentData().contains(KEY) || c.getPersistentData().contains(KEY)) return false;
        try {
            return pulling(c)==null && drawn(h)==null;
        } catch (ReflectiveOperationException | LinkageError failure) { return false; }
    }

    public static boolean claim(ServerPlayer owner, UUID order, AbstractHorse h, Entity c, BlockPos hitch) {
        if (!eligible(owner,h,c,hitch)) return false;
        var a=h.getPersistentData();
        var b=c.getPersistentData();
        if (a.contains(KEY) || b.contains(KEY))
            return owned(order,h,c) && a.getCompound(KEY).equals(marker(order,owner.getUUID(),c.getUUID(),hitch)) && attached(h,c);
        try {
            if (pulling(c)!=null || drawn(h)!=null) return false;
            hitch(c,h);
            if (!attached(h,c)) {
                if (pulling(c)==h) hitch(c,null);
                return false;
            }
            a.put(KEY,marker(order,owner.getUUID(),c.getUUID(),hitch));
            b.put(KEY,marker(order,owner.getUUID(),h.getUUID(),hitch));
            hold(h);
            return true;
        } catch (ReflectiveOperationException | LinkageError failure) { return false; }
    }

    // Temporary goal. Never persist NoAI on an animal, even across a restart midway through a job.
    private static final class Harness extends Goal {
        Harness() { setFlags(EnumSet.of(Flag.MOVE,Flag.JUMP)); }
        @Override public boolean canUse() { return true; }
    }

    private static void hold(AbstractHorse h) {
        if (h.goalSelector.getAvailableGoals().stream().noneMatch(w -> w.getGoal() instanceof Harness))
            h.goalSelector.addGoal(0,new Harness());
        h.getNavigation().stop();
        h.setXxa(0);
        h.setZza(0);
        h.setDeltaMovement(0,h.getDeltaMovement().y,0);
    }

    // Astikor restores PullingUUID itself. Never reattach a detached animal or replace a missing partner.
    static boolean secureFreight(UUID order, UUID owner, AbstractHorse h, Entity c, BlockPos hitch, Direction forward) {
        if (!owned(order,h,c) || !attached(h,c) || !ready(h,c)
                || h.getOwnerUUID()!=null && !owner.equals(h.getOwnerUUID())
                || !h.getPersistentData().getCompound(KEY).equals(marker(order,owner,c.getUUID(),hitch))) return false;
        hold(h);
        face(h,forward);
        return true;
    }

    private static void face(AbstractHorse h, Direction heading) {
        h.setYRot(heading.toYRot());
        h.setYHeadRot(heading.toYRot());
        h.setYBodyRot(heading.toYRot());
    }

    public static boolean drive(UUID order, AbstractHorse h, Entity c, Direction heading) {
        return drive(order,h,c,heading,false);
    }

    // Back up without swinging the shafts through the horse. Astikor still moves the cart.
    static boolean drive(UUID order, AbstractHorse h, Entity c, Direction heading, boolean backwards) {
        if (!owned(order,h,c) || !attached(h,c) || !ready(h,c) || !heading.getAxis().isHorizontal()) return false;
        hold(h);
        face(h,heading);
        var start=h.position();
        var step=Vec3.atLowerCornerOf(heading.getNormal()).scale(backwards ? -.12 : .12);
        h.move(MoverType.SELF,step);
        return h.position().subtract(start).dot(step) > .0001;
    }

    public static boolean release(UUID order, AbstractHorse h, Entity c) {
        if (!owned(order,h,c)) return false;
        try {
            var puller=pulling(c);
            if (puller!=null && puller!=h) return false;
            if (puller==h) hitch(c,null);
            if (pulling(c)!=null) return false;
            h.goalSelector.removeAllGoals(g -> g instanceof Harness);
            h.getPersistentData().remove(KEY);
            c.getPersistentData().remove(KEY);
            return true;
        } catch (ReflectiveOperationException | LinkageError failure) { return false; }
    }
}
