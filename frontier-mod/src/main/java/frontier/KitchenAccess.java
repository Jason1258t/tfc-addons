package frontier;

import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

/** The contracted pot is paired with an L1 endpoint or a personally placed, titled pantry. */
record KitchenAccess(Mob npc, ChestBlockEntity store, BlockEntity pot) {
    record Binding(UUID order, UUID town, UUID owner, UUID cook, UUID vacancy,
                   BlockPos core, BlockPos pot, BlockPos store, boolean local, Supper.Reservation reservation,UUID fromPot) {
        Binding(UUID order,UUID town,UUID owner,UUID cook,UUID vacancy,
                BlockPos core,BlockPos pot,BlockPos store,boolean local,Supper.Reservation reservation) {
            this(order,town,owner,cook,vacancy,core,pot,store,local,reservation,null);
        }

        boolean single() { return reservation!=null && reservation.count()==1; }
        int count() { return single() ? 1 : 2; }

        boolean sameKitchen(Binding other) {
            return core.equals(other.core) && owner.equals(other.owner) && town.equals(other.town)
                    && cook.equals(other.cook) && vacancy.equals(other.vacancy)
                    && pot.equals(other.pot) && store.equals(other.store) && local==other.local;
        }

        Binding(UUID order, UUID town, UUID owner, UUID cook, UUID vacancy,
                BlockPos core, BlockPos pot, BlockPos store, boolean local) {
            this(order,town,owner,cook,vacancy,core,pot,store,local,null);
        }

        Binding(UUID order, UUID town, UUID owner, UUID cook, UUID vacancy,
                BlockPos core, BlockPos pot, BlockPos store) {
            this(order,town,owner,cook,vacancy,core,pot,store,false);
        }

        Binding {
            if (reservation!=null && (!local || reservation.worker()==owner.equals(reservation.first().buyer())
                    || reservation.second()!=null && !owner.equals(reservation.second().buyer())))
                throw new IllegalArgumentException("Проверьте местную кухню и назначение порций");
            if (fromPot!=null && (reservation==null || reservation.count()!=1 || order.equals(fromPot)))
                throw new IllegalArgumentException("Неверная связь с оставшейся порцией");
            core = core.immutable();
            pot = pot.immutable();
            store = store.immutable();
            // The marker on the vanilla chest and the TFC inventory share a single chunk save.
            if (store.equals(pot) || store.getY() != pot.getY() || store.getX() >> 4 != pot.getX() >> 4
                    || store.getZ() >> 4 != pot.getZ() >> 4 || !pot.closerThan(core, 64) || !store.closerThan(core, 64))
                throw new IllegalArgumentException("Для кухни нужны котелок и сундук на одном уровне в одном чанке у поста");
        }
    }

    static final class Witness {
        private WeakReference<LevelChunk> chunk;
        private WeakReference<BlockEntity> previousPot, previousStore;

        boolean matches(ServerLevel level, KitchenAccess actual) {
            var pos=actual.pot.getBlockPos();
            var loaded=level.getChunkSource().getChunkNow(pos.getX() >> 4,pos.getZ() >> 4);
            return loaded!=null && (chunk==null || chunk.get()!=loaded
                    || previousStore.get()==actual.store && previousPot.get()==actual.pot);
        }

        boolean observe(ServerLevel level, KitchenAccess actual) {
            var pos = actual.pot.getBlockPos();
            var loaded = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (loaded == null) return false;
            if (chunk != null && chunk.get() == loaded)
                return previousStore.get() == actual.store && previousPot.get() == actual.pot;
            chunk = new WeakReference<>(loaded);
            previousPot = new WeakReference<>(actual.pot);
            previousStore = new WeakReference<>(actual.store);
            return true;
        }
    }

    static boolean authorized(Binding b, SettlementRoster roster, SettlementPayroll payroll, ResidentRoutineData routines) {
        if (roster.quarantined() || payroll.quarantined() || routines.quarantined()
                || payroll.held(b.core.asLong()) || roster.claimed(b.store.asLong())) return false;
        var town = roster.town(b.town);
        if (town == null || town.core() != b.core.asLong() || !town.owner().equals(b.owner)) return false;
        var person = town.resident(b.cook);
        var job = town.vacancy(b.vacancy);
        var pay = payroll.account(b.cook);
        if (person == null || person.phase()!=SettlementRoster.Phase.HIRED || person.missingSince()!=-1
                || !person.vacancy().equals(b.vacancy) || job == null || !job.role().equals("cook")
                || job.work()!=b.pot.asLong() || !job.workBlock().equals("tfc:pot")
                || pay == null || pay.status()!=SettlementPayroll.Status.OPEN
                || pay.reason()!=SettlementPayroll.Reason.NONE || pay.core()!=town.core()) return false;
        for (var t : roster.towns()) {
            var places = routines.places(t.core(), t.owner());
            if (places.food()!=null && places.food().pos()==b.store.asLong()
                    || places.leisure()!=null && places.leisure().pos()==b.store.asLong()) return false;
        }
        return true;
    }

    static boolean titled(Binding b, CompoundTag data) {
        return b.local && PrivateEmployment.marker(b.town,b.owner,b.store.asLong()).equals(data.get(PrivateEmployment.KEY))
                && !data.contains(CourierOrder.KEY) && !data.contains(SettlementImmigration.OWNER)
                && !data.contains("FrontierDairyOrder") && !data.contains("FrontierFarmWork")
                && !data.contains("FrontierFieldOrder");
    }

    // Reading lock components avoids saving the whole chest, which can mutate TFC creation dates.
    private static ChestBlockEntity inspectChest(ServerLevel level, Binding b, ServerPlayer owner) {
        TerritoryGuard.site(owner,b.town,b.store,false);
        var state=level.getBlockState(b.store);
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE
                || !(level.getBlockEntity(b.store) instanceof ChestBlockEntity chest) || chest.getLootTable()!=null
                || chest.collectComponents().has(DataComponents.LOCK) || ChestBlock.isChestBlockedAt(level,b.store))
            return null;
        return chest;
    }

    static KitchenAccess check(ServerLevel level, Binding b, ServerPlayer owner) {
        return check(level,b,owner,false);
    }

    static KitchenAccess check(ServerLevel level, Binding b, ServerPlayer owner, boolean readOnly) {
        if (owner == null || owner.serverLevel()!=level || !owner.isAlive() || !b.owner.equals(owner.getUUID())
                || owner.isSpectator() || !owner.mayBuild() || owner.distanceToSqr(Vec3.atCenterOf(b.core))>4096
                || !authorized(b, SettlementRoster.get(level), SettlementPayroll.get(level), ResidentRoutineData.get(level)))
            return null;
        if (!(level.getEntity(b.cook) instanceof Mob npc) || !npc.isAlive() || npc.isRemoved() || npc.isPassenger()) return null;
        var positions = new BlockPos[]{b.core, b.store, b.pot, npc.blockPosition()};
        for (var p : positions)
            if (!level.isInWorldBounds(p) || level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4)==null
                    || !level.getWorldBorder().isWithinBounds(p) || !level.mayInteract(owner,p)) return null;
        if (!(level.getBlockEntity(b.core) instanceof FactoriaCoreBlockEntity be) || !b.owner.equals(be.owner())
                || !SettlementService.hiringOpen(be) || !CourierAccess.permitted(level, owner, positions)) return null;
        var id = new VisitorIdentity(b.cook, b.owner, level.dimension().location().toString(), b.core);
        var found = EasyNpcBridge.find(b.cook, level);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(id, level, found.handle())
                || EasyNpcBridge.entity(found.handle())!=npc) return null;
        var pot = level.getBlockEntity(b.pot);
        if (pot==null || pot.isRemoved()
                || !BuiltInRegistries.BLOCK.getKey(pot.getBlockState().getBlock()).toString().equals("tfc:pot")) return null;
        try {
            ChestBlockEntity chest;
            if (readOnly) chest=inspectChest(level,b,owner);
            else {
                TerritoryGuard.storage(owner,b.town,b.store,false);
                chest=SettlementService.farmChest(level,b.store,owner);
            }
            if (chest==null || chest.isRemoved()) return null;
            var data = chest.getPersistentData();
            if (data.contains("FrontierFarmWork") || data.contains("FrontierFieldOrder")) return null;
            if (b.local) {
                if (!titled(b,data) || Territory.get(level).chest(b.town,b.owner,b.store,false)==null) return null;
                return new KitchenAccess(npc,chest,pot);
            }
            var stamp = data.getCompound(CourierOrder.KEY);
            if (PrivateEmployment.marked(chest) || data.contains(SettlementImmigration.OWNER)
                    || data.contains("FrontierDairyOrder") || !stamp.hasUUID("Order")
                    || !"Delivered".equals(stamp.getString("Step"))) return null;
            var order = CourierJob.status(owner, stamp.getUUID("Order"));
            if (order.phase()!=CourierJob.Phase.DONE || !b.store.equals(order.receiver())) return null;
            return new KitchenAccess(npc, chest, pot);
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            return null;
        }
    }
}
