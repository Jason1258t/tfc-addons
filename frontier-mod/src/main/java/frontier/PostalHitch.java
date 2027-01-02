package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import static frontier.Territory.require;

/** A founder opens the staff page with their own attached hand cart, releases it
 * through Astikor, waits for its reverse index to clear, then confirms the same pair. */
public final class PostalHitch {
    private PostalHitch() {}
    private static final String KEY="FrontierPostalHitch";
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
        if (worker==null || (!worker.getUUID().equals(saved) && attaching.get()!=cart)) return false;
        try {
            var town=resolve(cart,worker);
            if (town==null || !seal(cart,worker,town).equals(cart.getPersistentData().getCompound(KEY))
                    || HorseTeam.drawn(worker)!=null) return false;
            var config=cart.getClass().getMethod("getConfig").invoke(cart);
            var entry=config.getClass().getField("pullEntities").get(config);
            return entry.getClass().getMethod("get").invoke(entry) instanceof java.util.List<?> list
                    && (list.contains("minecraft:player") || list.contains("easy_npc:humanoid"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) { return false; }
    }

    private static SettlementRoster.Town available(ServerPlayer actor,Entity cart,Entity worker) {
        var town=resolve(cart,worker);
        if (town==null || !actor.getUUID().equals(town.owner()) || !actor.isAlive() || actor.isSpectator()
                || !actor.mayBuild() || actor.level()!=worker.level() || !((Container)cart).isEmpty()
                || actor.distanceToSqr(cart)>36 || actor.distanceToSqr(worker)>36
                || !actor.serverLevel().mayInteract(actor,worker.blockPosition())
                || !actor.serverLevel().mayInteract(actor,cart.blockPosition())
                || !actor.hasLineOfSight(worker) || !actor.hasLineOfSight(cart)
                || !CourierAccess.permitted(actor.serverLevel(),actor,new BlockPos[]{cart.blockPosition(),worker.blockPosition()}))
            return null;
        var l=actor.serverLevel();
        var id=worker.getUUID();
        return CourierJob.pending(l,id) || WarehouseVisit.pending(l,id)
                || LandDevelopment.pending(l,id) || KeeperLunch.pending(l,id) || MunicipalLunch.pending(l,id)?null:town;
    }

    // The cart UUID is kept on the actor's single-use page. No open page grants a hitch by itself.
    static UUID preview(ServerPlayer actor,Mob worker,boolean give) {
        if (!net.neoforged.fml.ModList.get().isLoaded("astikorcartsredux")) return null;
        try {
            Entity puller=give?actor:worker;
            var cart=HorseTeam.drawn(puller);
            if (cart==null || HorseTeam.pulling(cart)!=puller) return null;
            var town=available(actor,cart,worker);
            if (town==null) return null;
            if (give ? HorseTeam.drawn(worker)!=null :
                    !seal(cart,worker,town).equals(cart.getPersistentData().getCompound(KEY))) return null;
            return cart.getUUID();
        } catch (ReflectiveOperationException | LinkageError incompatible) { return null; }
    }

    static boolean assigned(Entity worker) {
        if (!net.neoforged.fml.ModList.get().isLoaded("astikorcartsredux")) return false;
        try {
            var cart=HorseTeam.drawn(worker);
            return cart!=null && cart.isAlive() && HorseTeam.pulling(cart)==worker
                    && cart.getPersistentData().contains(KEY);
        } catch (ReflectiveOperationException | LinkageError incompatible) { return false; }
    }

    static void apply(ServerPlayer actor,SettlementRoster.Town town,MailMenu.Offer offer) {
        var l=actor.serverLevel();
        var cart=l.getEntity(offer.cart());
        var worker=l.getEntity(offer.target());
        require(cart!=null && worker!=null && town==available(actor,cart,worker)
                && offer.employee().equals(town.residence(offer.target())),"Проверьте курьера и пустую тележку у ящика");
        try {
            var method=cart.getClass().getMethod("setPulling",Entity.class);
            if (offer.action().equals("unhitch")) {
                require(offer.cart().equals(preview(actor,(Mob)worker,false)),"Сцепка изменилась");
                method.invoke(cart,(Object)null);
                require(HorseTeam.pulling(cart)==null,"Не удалось отцепить тележку");
                cart.getPersistentData().remove(KEY);
                return;
            }
            require(offer.action().equals("hitch") && HorseTeam.drawn(actor)==null && HorseTeam.drawn(worker)==null
                    && HorseTeam.pulling(cart)==null && attaching.get()==null,"Сначала отцепите тележку от себя");
            attach(cart,worker,town,method);
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            throw new IllegalStateException("Не удалось изменить сцепку Astikor",incompatible);
        }
    }

    private static void attach(Entity cart,Entity worker,SettlementRoster.Town town,java.lang.reflect.Method method)
            throws ReflectiveOperationException {
        var data=cart.getPersistentData();
        boolean linked=false;
        data.put(KEY,seal(cart,worker,town));
        attaching.set(cart);
        try {
            method.invoke(cart,worker);
            linked=HorseTeam.pulling(cart)==worker && HorseTeam.drawn(worker)==cart;
            require(linked,"Тележка не приняла сцепку");
        } finally {
            attaching.remove();
            if (!linked) {
                data.remove(KEY);
                if (HorseTeam.pulling(cart)==worker) method.invoke(cart,(Object)null);
            }
        }
    }
}
