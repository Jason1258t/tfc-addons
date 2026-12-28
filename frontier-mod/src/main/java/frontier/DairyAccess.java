package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/** Re-resolve the exact employment and live endpoints. Never keep entity references across ticks. */
record DairyAccess(Entity npc, Entity cow, ChestBlockEntity chest, BlockEntity barrel) {
    record Binding(UUID order, UUID town, UUID owner, BlockPos core, UUID vacancy, UUID worker,
                   BlockPos work, UUID animal, BlockPos receiver) {}

    static boolean permitted(ServerLevel level, Binding b) {
        var roster = SettlementRoster.get(level);
        var payroll = SettlementPayroll.get(level);
        if (roster.quarantined() || payroll.quarantined() || payroll.held(b.core.asLong())
                || ResidentRoutineData.get(level).quarantined()) return false;
        var town = roster.town(b.town);
        if (town == null || town.core() != b.core.asLong() || !town.owner().equals(b.owner)
                || !level.hasChunkAt(b.core) || !(level.getBlockEntity(b.core) instanceof FactoriaCoreBlockEntity core)
                || !b.owner.equals(core.owner()) || !core.isFormed()) return false;
        var resident = town.resident(b.worker);
        var vacancy = town.vacancy(b.vacancy);
        var account = payroll.account(b.worker);
        return resident != null && resident.phase() == SettlementRoster.Phase.HIRED
                && resident.missingSince() == -1 && resident.vacancy().equals(b.vacancy) && vacancy != null && vacancy.role().equals("husbandry")
                && vacancy.work() == b.work.asLong() && vacancy.workBlock().equals("minecraft:chest")
                && account != null && account.core() == town.core() && account.status() == SettlementPayroll.Status.OPEN
                && account.reason() == SettlementPayroll.Reason.NONE;
    }

    static DairyAccess check(ServerLevel level, Binding b, ServerPlayer owner) {
        if (!permitted(level, b) || owner == null || !owner.getUUID().equals(b.owner) || !owner.isAlive()
                || owner.isSpectator() || !owner.mayBuild() || owner.level() != level
                || owner.distanceToSqr(Vec3.atCenterOf(b.core)) > 64*64) return null;
        var identity = new VisitorIdentity(b.worker, b.owner, level.dimension().location().toString(), b.core);
        var found = EasyNpcBridge.find(b.worker, level);
        if (!found.ok() || found.handle() == null || !EasyNpcBridge.owned(identity, level, found.handle())) return null;
        Entity npc = EasyNpcBridge.entity(found.handle());
        Entity cow = level.getEntity(b.animal);
        if (npc == null || !npc.isAlive() || !npc.getUUID().equals(b.worker) || !DairyTfc.cow(cow)) return null;
        for (var p : new BlockPos[]{b.work, b.receiver, cow.blockPosition(), npc.blockPosition()}) {
            if (!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p) || !p.closerThan(b.core, 64)
                    || !level.mayInteract(owner, p)) return null;
        }
        var state = level.getBlockState(b.work);
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                || !(level.getBlockEntity(b.work) instanceof ChestBlockEntity chest)
                || chest.getLootTable() != null || chest.saveCustomOnly(level.registryAccess()).contains("Lock")
                || !chest.canOpen(owner) || ChestBlock.isChestBlockedAt(level, b.work)) return null;
        for (var town : SettlementRoster.get(level).towns()) {
            for (var v : town.vacancies()) if (v.work() == b.receiver.asLong()) return null;
        }
        var barrel = level.getBlockEntity(b.receiver);
        if (barrel == null || !BuiltInRegistries.BLOCK.getKey(barrel.getBlockState().getBlock()).toString()
                .equals("tfc:wood/barrel/oak")) return null;
        if (!allowed(level, owner, npc, cow, b)) return null;
        return new DairyAccess(npc, cow, chest, barrel);
    }

    // A team claim requires both its actual owner and independent FTB approval for the adapter.
    private static boolean allowed(ServerLevel level, ServerPlayer owner, Entity npc, Entity cow, Binding b) {
        if (!ModList.get().isLoaded("ftbchunks")) return true;
        try {
            String prefix = "dev.ftb.mods.ftbchunks.api.";
            Object api = Class.forName(prefix+"FTBChunksAPI").getMethod("api").invoke(null);
            var type = Class.forName(prefix+"FTBChunksAPI$API");
            if (!(boolean) type.getMethod("isManagerLoaded").invoke(api)) return false;
            Object manager = type.getMethod("getManager").invoke(api);
            var key = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
            var managerType = Class.forName(prefix+"ClaimedChunkManager");
            var policy = Class.forName(prefix+"Protection");
            var denied = managerType.getMethod("shouldPreventInteraction", Entity.class, InteractionHand.class,
                    BlockPos.class, policy, Entity.class);
            var adapter = DairyTfc.adapter(level, npc);
            for (var pos : new BlockPos[]{b.work, b.receiver, cow.blockPosition(), npc.blockPosition()}) {
                Object claim = managerType.getMethod("getChunk", key).invoke(manager,
                        key.getConstructor(Level.class, BlockPos.class).newInstance(level, pos));
                if (claim != null) {
                    var data = Class.forName(prefix+"ClaimedChunk").getMethod("getTeamData").invoke(claim);
                    var team = Class.forName(prefix+"ChunkTeamData").getMethod("getTeam").invoke(data);
                    var id = Class.forName("dev.ftb.mods.ftbteams.api.Team").getMethod("getOwner").invoke(team);
                    if (!owner.getUUID().equals(id)) return false;
                }
            }
            for (var actor : new ServerPlayer[]{owner, adapter}) {
                if ((boolean) denied.invoke(manager, actor, InteractionHand.MAIN_HAND, b.work,
                        policy.getField("INTERACT_BLOCK").get(null), null)
                        || (boolean) denied.invoke(manager, actor, InteractionHand.MAIN_HAND, b.receiver,
                        policy.getField("INTERACT_BLOCK").get(null), null)
                        || (boolean) denied.invoke(manager, actor, InteractionHand.MAIN_HAND, cow.blockPosition(),
                        policy.getField("INTERACT_ENTITY").get(null), cow)) return false;
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            throw new IllegalStateException("FTB Chunks access unavailable", incompatible);
        }
    }
}
