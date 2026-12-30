package frontier;

import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;

/** Isolated server pilot. A founder offers their own attached hand cart, releases it
 * through Astikor, waits for its reverse index to clear, then confirms the same pair. */
public final class PostalHitch {
    private PostalHitch() {}
    private static final String KEY="FrontierPostalHitch";
    private record Offer(UUID cart, UUID worker, UUID town, SettlementResidency.Person job, long until) {}
    private static final WeakHashMap<ServerPlayer,Offer> offers=new WeakHashMap<>();
    private static final ThreadLocal<Entity> attaching=new ThreadLocal<>();

    private static SettlementRoster.Town resolve(Entity cart, Entity worker) {
        if (!(cart.level() instanceof ServerLevel l) || !l.getServer().isSameThread()
                || !(worker instanceof Mob mob) || worker.level()!=l || !worker.isAlive() || !cart.isAlive()
                || cart.isVehicle() || cart.isPassenger() || mob.isVehicle() || mob.isPassenger()
                || cart.distanceToSqr(mob)>16 || !(cart instanceof Container)
                || l.getEntity(worker.getUUID())!=worker || l.getEntity(cart.getUUID())!=cart
                || !BuiltInRegistries.ENTITY_TYPE.getKey(cart.getType()).toString().startsWith("tfcastikorcarts:hand_cart/")
                || !BuiltInRegistries.ENTITY_TYPE.getKey(worker.getType()).toString().equals("easy_npc:humanoid")) return null;
        var roster=SettlementRoster.get(l);
        var town=roster.townOf(mob.getUUID());
        if (roster.quarantined() || town==null) return null;
        var job=town.residence(mob.getUUID());
        if (!MailStaff.eligible(job,town.owner()) || !PrivatePayroll.COURIER.equals(job.profession())) return null;
        var found=EasyNpcBridge.find(mob.getUUID(),l);
        return found.ok() && found.handle()!=null && EasyNpcBridge.entity(found.handle())==mob
                && EasyNpcBridge.owned(SettlementService.identity(l,town,mob.getUUID()),l,found.handle())?town:null;
    }

    private static CompoundTag seal(Entity cart, Entity worker, SettlementRoster.Town town) {
        var tag=new CompoundTag();
        tag.putUUID("Cart",cart.getUUID());
        tag.putUUID("Worker",worker.getUUID());
        tag.putUUID("Town",town.id());
        tag.putUUID("Owner",town.owner());
        tag.putLong("Since",town.residence(worker.getUUID()).since());
        return tag;
    }

    /** The only exceptions are the scoped call below and Astikor restoring its own saved UUID. */
    public static boolean permits(Entity cart,Entity worker,UUID saved) {
        if (attaching.get()!=cart && !worker.getUUID().equals(saved)) return false;
        try {
            var town=resolve(cart,worker);
            if (town==null || !seal(cart,worker,town).equals(cart.getPersistentData().getCompound(KEY))
                    || HorseTeam.drawn(worker)!=null) return false;
            var config=cart.getClass().getMethod("getConfig").invoke(cart);
            var entry=config.getClass().getField("pullEntities").get(config);
            return entry.getClass().getMethod("get").invoke(entry) instanceof java.util.List<?> list
                    && list.contains("easy_npc:humanoid");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) { return false; }
    }

    private static SettlementRoster.Town available(ServerPlayer actor,Entity cart,Entity worker) {
        var town=resolve(cart,worker);
        if (town==null || !actor.getUUID().equals(town.owner()) || !actor.isAlive() || actor.isSpectator()
                || !actor.mayBuild() || actor.level()!=worker.level() || !((Container)cart).isEmpty()
                || actor.distanceToSqr(cart)>36 || actor.distanceToSqr(worker)>36
                || !actor.hasLineOfSight(worker) || !actor.hasLineOfSight(cart)
                || !CourierAccess.permitted(actor.serverLevel(),actor,new BlockPos[]{cart.blockPosition(),worker.blockPosition()}))
            return null;
        var l=actor.serverLevel();
        var id=worker.getUUID();
        return CourierJob.pending(l,id) || WarehouseVisit.pending(l,id)
                || LandDevelopment.pending(l,id) || KeeperLunch.pending(l,id) || MunicipalLunch.pending(l,id)?null:town;
    }

    public static boolean offer(ServerPlayer actor,Entity cart,Entity worker) throws ReflectiveOperationException {
        var town=available(actor,cart,worker);
        if (town==null || HorseTeam.drawn(actor)!=cart || HorseTeam.pulling(cart)!=actor || HorseTeam.drawn(worker)!=null)
            return false;
        offers.put(actor,new Offer(cart.getUUID(),worker.getUUID(),town.id(),town.residence(worker.getUUID()),
                actor.serverLevel().getGameTime()+200));
        return true;
    }

    public static boolean confirm(ServerPlayer actor,Entity cart,Entity worker) throws ReflectiveOperationException {
        if (!actor.serverLevel().getServer().isSameThread()) return false;
        var offer=offers.remove(actor);
        if (offer==null || !offer.cart.equals(cart.getUUID()) || !offer.worker.equals(worker.getUUID())
                || actor.serverLevel().getGameTime()>=offer.until || attaching.get()!=null) return false;
        var town=available(actor,cart,worker);
        if (town==null || !offer.town.equals(town.id()) || !offer.job.equals(town.residence(worker.getUUID()))
                || HorseTeam.drawn(actor)!=null || HorseTeam.drawn(worker)!=null || HorseTeam.pulling(cart)!=null) return false;
        var method=cart.getClass().getMethod("setPulling",Entity.class);
        var data=cart.getPersistentData();
        boolean linked=false;
        data.put(KEY,seal(cart,worker,town));
        attaching.set(cart);
        try {
            method.invoke(cart,worker);
            linked=HorseTeam.pulling(cart)==worker && HorseTeam.drawn(worker)==cart;
            return linked;
        } finally {
            attaching.remove();
            if (!linked) {
                data.remove(KEY);
                if (HorseTeam.pulling(cart)==worker) method.invoke(cart,(Object)null);
            }
        }
    }
}
