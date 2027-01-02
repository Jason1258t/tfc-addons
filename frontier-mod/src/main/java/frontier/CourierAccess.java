package frontier;

import java.util.Objects;
import java.util.UUID;
import frontier.SettlementResidency.Form;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/** Re-resolve the employer, town, live NPC and both physical endpoints on every visit. */
record CourierAccess(Binding binding, Mob mob, ChestBlockEntity source, ChestBlockEntity receiver) {
    record Binding(UUID town, UUID founder, BlockPos core, UUID owner, UUID worker,
                   Form form, UUID job, BlockPos source, BlockPos receiver) {
        Binding {
            core = core.immutable();
            source = source.immutable();
            receiver = receiver.immutable();
            var center = core.atY(source.getY());
            if (form == Form.INDEPENDENT || source.equals(receiver) || source.getY() != receiver.getY()
                    || Math.abs((long)source.getY() - core.getY()) > 32
                    || source.distManhattan(center) > 48 || receiver.distManhattan(center) > 48
                    || form == Form.MUNICIPAL && !owner.equals(founder)
                    || form == Form.PRIVATE && !worker.equals(job))
                throw new IllegalArgumentException("Проверьте нанимателя и адреса складов на одном уровне");
        }
    }

    static boolean privateCanWork(ServerLevel level, UUID npc, UUID employer) {
        return PrivateEmployment.canWork(level,npc,employer);
    }

    static Binding employment(SettlementRoster.Town town, SettlementPayroll payroll, UUID owner,
                              UUID worker, BlockPos receiver) {
        return employment(town,payroll,owner,worker,receiver,null,false);
    }

    static Binding lunch(SettlementRoster.Town town, SettlementPayroll payroll, UUID owner, UUID worker,BlockPos receiver) {
        return employment(town,payroll,owner,worker,receiver,null,true);
    }

    private static Binding employment(SettlementRoster.Town town, SettlementPayroll payroll, UUID owner,
                                      UUID worker,BlockPos receiver,BlockPos bin,boolean lunch) {
        var person = town.residence(worker);
        if (person == null || person.contract() == null || !(PrivatePayroll.ROLE.equals(person.profession())
                || lunch && person.form()==Form.PRIVATE && PrivatePayroll.COURIER.equals(person.profession()))
                || !("minecraft:chest".equals(person.workBlock()) || person.form()==Form.MUNICIPAL
                    && person.workBlock().startsWith("tfc:wood/chest/"))) return null;
        UUID job;
        if (person.form() == Form.MUNICIPAL) {
            var resident = town.resident(worker);
            var account = payroll.account(worker);
            if (!town.owner().equals(owner) || resident == null || resident.missingSince() != -1
                    || payroll.quarantined() || payroll.held(town.core()) || account == null
                    || account.core() != town.core() || account.status() != SettlementPayroll.Status.OPEN
                    || account.reason() != SettlementPayroll.Reason.NONE) return null;
            job = resident.vacancy();
        } else {
            if (person.form() != Form.PRIVATE || !owner.equals(person.contract().employer())) return null;
            job = person.contract().id();
        }
        return new Binding(town.id(), town.owner(), BlockPos.of(town.core()), owner, worker,
                person.form(), job, bin==null?BlockPos.of(person.work()):bin, receiver);
    }

    static boolean dedicated(SettlementRoster roster, ResidentRoutineData routines, Binding b) {
        return dedicated(roster,routines,b,null);
    }

    private static boolean dedicated(SettlementRoster roster, ResidentRoutineData routines, Binding b,CourierOrder.Supply supply) {
        long dest = b.receiver.asLong(), work = b.source.asLong();
        // An unpaid private cash box remains reserved after its employee leaves the census.
        if (roster.quarantined() || routines.quarantined() || supply==null && roster.claimed(dest)) return false;
        for (var t : roster.towns()) {
            if (t.core() == dest || t.homes().contains(dest) || Objects.equals(t.treasury(), dest)
                    || Objects.equals(t.treasury(), work)) return false;
            for (var v : t.vacancies()) if (v.work()==dest && (supply==null || !v.id().equals(supply.vacancy()))) return false;
            for (var p : t.settlers()) {
                if (p.work() == dest || p.work() == work && !p.npc().equals(b.worker)) return false;
                if (p.contract() != null && (Objects.equals(p.contract().privateChest(), dest)
                        || Objects.equals(p.contract().privateChest(), work))) return false;
            }
            var places = routines.places(t.core(), t.owner());
            for (var point : new ResidentRoutineData.Point[]{places.food(), places.leisure()})
                if (point != null && (point.pos() == dest || point.pos() == work)) return false;
        }
        return true;
    }

    static CourierAccess resolve(ServerLevel level, ServerPlayer actor, BlockPos core, UUID worker, BlockPos dest) {
        return resolve(level,actor,core,worker,dest,false,null,null);
    }

    static CourierAccess returning(ServerLevel level, ServerPlayer actor, CourierOrder o) {
        if (!o.canReturnDirectly()) return null;
        var b=o.b;
        var a=resolve(level,actor,b.core(),b.worker(),b.receiver(),true,null,null);
        return a!=null && a.binding.equals(b) && o.confirmed(new CourierOrder.Port(a.source),null) ? a : null;
    }

    private static CourierAccess resolve(ServerLevel level, ServerPlayer actor, BlockPos core, UUID worker,
                                         BlockPos dest,boolean sourceOnly,BlockPos bin,CourierOrder.Supply supply) {
        if (MailRoutes.pending(level,worker) || KitchenPurchase.pending(level,worker) || actor == null || actor.level() != level || !actor.isAlive() || actor.isSpectator() || !actor.mayBuild()
                || actor.distanceToSqr(Vec3.atCenterOf(core)) > 4096) return null;
        var roster = SettlementRoster.get(level);
        var town = roster.townOf(worker);
        if (roster.quarantined() || town == null || core.asLong() != town.core()) return null;
        var b = employment(town, SettlementPayroll.get(level), actor.getUUID(), worker, dest,bin,false);
        if (b == null || !dedicated(roster, ResidentRoutineData.get(level), b,supply)
                || b.form == Form.PRIVATE && !privateCanWork(level, worker, b.owner)) return null;
        var id = new VisitorIdentity(worker, b.founder, level.dimension().location().toString(), core);
        var found = EasyNpcBridge.find(worker, level);
        if (!found.ok() || found.handle() == null || !EasyNpcBridge.owned(id, level, found.handle())
                || !(EasyNpcBridge.entity(found.handle()) instanceof Mob mob) || !mob.isAlive()
                || mob.isRemoved() || level.getEntity(worker) != mob || mob.isPassenger()) return null;
        BlockPos[] positions = sourceOnly ? new BlockPos[]{core,b.source,mob.blockPosition()}
                : new BlockPos[]{core,b.source,dest,mob.blockPosition()};
        for (var pos : positions)
            if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null
                    || !level.mayInteract(actor, pos)) return null;
        if (!permitted(level, actor, positions)
                || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !b.founder.equals(be.owner()) || !SettlementService.hiringOpen(be)) return null;
        if (supply!=null) return builderRoute(level,actor,town,b,mob,supply);
        ChestBlockEntity source,receiver;
        try {
            source=endpoint(level,actor,b,b.source);
            if (sourceOnly) {
                if (b.form!=Form.MUNICIPAL || source==null || PrivateEmployment.marked(source)) return null;
                if (WarehouseSupply.at(level,b.source)==null) TerritoryGuard.storage(actor,b.town,b.source,false);
                return new CourierAccess(b,mob,source,null);
            }
            receiver=endpoint(level,actor,b,dest);
        } catch (IllegalStateException|IllegalArgumentException denied) { return null; }
        if (source == null || receiver == null || source == receiver || PrivateEmployment.marked(receiver)
                || b.form == Form.MUNICIPAL && PrivateEmployment.marked(source)) return null;
        return TerritoryGuard.stores(actor,b,false) ? new CourierAccess(b, mob, source, receiver) : null;
    }

    static CourierAccess supply(ServerLevel level,ServerPlayer actor,BlockPos core,UUID worker,BlockPos source,
                                BlockPos receiver,CourierOrder.Supply supply) {
        if (supply==null || source==null) return null;
        try {
            return resolve(level,actor,core,worker,receiver,false,source,supply);
        } catch (IllegalArgumentException|IllegalStateException unavailable) { return null; }
    }

    // Only the named builder's workplace is exempt from the ordinary dedicated receiver rule.
    private static CourierAccess builderRoute(ServerLevel level,ServerPlayer actor,SettlementRoster.Town town,
                                               Binding b,Mob mob,CourierOrder.Supply supply) {
        if (b.form!=Form.MUNICIPAL || b.worker.equals(supply.builder())) return null;
        var job=town.vacancy(b.job);
        var dest=town.vacancy(supply.vacancy());
        var payroll=SettlementPayroll.get(level);
        var roster=SettlementRoster.get(level);
        if (job==null || dest==null || dest.work()!=b.receiver.asLong() || !SettlementService.available(level,job)
                || job.work()!=b.source.asLong() && roster.claimed(b.source.asLong())
                || !WarehouseVisit.paid(payroll.account(b.worker),town.core(),SettlementService.day(level))
                || MunicipalLunch.pending(level,b.worker)) return null;
        var c=SettlementService.context(actor,b.core,true);
        if (c.town()!=town || !StorageNetworks.permitted(c,b.receiver)) return null;
        var call=supply.material()!=null && !supply.build().equals(LandBook.NONE)
                ?HomeAssignment.receiving(c,supply,b)
                :new WarehouseVisit.Call(supply.build(),supply.builder(),supply.vacancy(),level.getGameTime());
        if (call!=null) WarehouseVisit.employee(c,call);
        var source=WarehouseSupply.connected(actor,town.id(),b.source);
        var receiver=TerritoryGuard.warehouse(actor,town,b.receiver);
        if (source==receiver || receiver.isRemoved() || PrivateEmployment.marked(receiver)
                || receiver.getPersistentData().contains(WarehouseSupply.KEY)
                || supply.slot()>=source.getContainerSize()
                || !supply.stamped(source.getPersistentData(),receiver.getPersistentData(),b)) return null;
        if (!supply.build().equals(LandBook.NONE) && !SettlementService.checkEvidence(level,town,false)) return null;
        return new CourierAccess(b,mob,source,receiver);
    }

    private static ChestBlockEntity endpoint(ServerLevel level,ServerPlayer actor,Binding b,BlockPos pos) {
        // A replaced TFC work chest must not fall through to a vanilla endpoint or vice versa.
        if (pos.equals(b.source) && b.form==Form.MUNICIPAL) {
            var job=SettlementRoster.get(level).town(b.town).vacancy(b.job);
            if (job==null || !job.workBlock().equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getKey(level.getBlockState(pos).getBlock()).toString())) return null;
        }
        if (WarehouseSupply.at(level,pos)!=null)
            return b.form==Form.MUNICIPAL?WarehouseSupply.connected(actor,b.town,pos):null;
        return chest(level,actor,pos);
    }

    private static ChestBlockEntity chest(ServerLevel level, ServerPlayer actor, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                || !(level.getBlockEntity(pos) instanceof ChestBlockEntity chest) || chest.isRemoved()
                || chest.getLootTable() != null || chest.components().has(DataComponents.LOCK)
                || chest.getPersistentData().contains(SettlementImmigration.OWNER)
                || chest.getPersistentData().contains("FrontierFarmWork")
                || chest.getPersistentData().contains("FrontierDairyOrder")
                || chest.saveCustomOnly(level.registryAccess()).contains("Lock")
                || !chest.canOpen(actor) || ChestBlock.isChestBlockedAt(level, pos)) return null;
        return chest;
    }

    // Same pilot boundary as FreeFarmCounter. A claim, including the operator's, requires a separate grant.
    static boolean permitted(ServerLevel level, ServerPlayer actor, BlockPos[] positions) {
        if (!ModList.get().isLoaded("ftbchunks")) return true;
        try {
            String prefix = "dev.ftb.mods.ftbchunks.api.";
            Object api = Class.forName(prefix+"FTBChunksAPI").getMethod("api").invoke(null);
            var type = Class.forName(prefix+"FTBChunksAPI$API");
            if (!(boolean) type.getMethod("isManagerLoaded").invoke(api)) return false;
            Object manager = type.getMethod("getManager").invoke(api);
            var key = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
            var managerType = Class.forName(prefix+"ClaimedChunkManager");
            var getter = managerType.getMethod("getChunk", key);
            var policy = Class.forName(prefix+"Protection");
            var interact = policy.getField("INTERACT_BLOCK").get(null);
            var denied = managerType.getMethod("shouldPreventInteraction", Entity.class, InteractionHand.class,
                    BlockPos.class, policy, Entity.class);
            for (var pos : positions)
                if (getter.invoke(manager, key.getConstructor(Level.class, BlockPos.class).newInstance(level,pos)) != null
                        || (boolean) denied.invoke(manager, actor, InteractionHand.MAIN_HAND, pos, interact, null))
                    return false;
            return true;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            return false;
        }
    }
}
