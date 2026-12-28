package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

record FieldAccess(Mob npc, ChestBlockEntity chest) {
    record Plot(UUID order, UUID town, UUID owner, UUID farmer, BlockPos core, BlockPos work, BlockPos soil, boolean market) {
        Plot at(BlockPos next) {
            return new Plot(order, town, owner, farmer, core, work, next.immutable(), market);
        }
        BlockPos plant() { return soil.above(); }
    }

    static FieldAccess check(ServerLevel level, Plot p, ServerPlayer owner) {
        if (owner == null || !owner.getUUID().equals(p.owner) || owner.level() != level || !owner.isAlive()
                || owner.isSpectator() || !owner.mayBuild() || owner.distanceToSqr(Vec3.atCenterOf(p.core)) > 4096
                || p.plant().getY() != p.work.getY() || p.plant().distManhattan(p.work) > 46) return null;
        var roster = SettlementRoster.get(level);
        var town = roster.town(p.town);
        if (roster.quarantined() || town == null || town.core() != p.core.asLong()
                || !town.owner().equals(p.owner) || town.resident(p.farmer) != null) return null;
        var person = town.independent(p.farmer);
        if (person == null || !p.farmer.equals(person.lotOwner()) || person.work() != p.work.asLong()) return null;
        if (!(level.getEntity(p.farmer) instanceof Mob mob) || !mob.isAlive() || mob.isRemoved() || mob.isPassenger()) return null;
        var positions = new BlockPos[]{p.core, p.work, p.soil, p.plant(), mob.blockPosition()};
        for (var pos : positions)
            if (!level.isInWorldBounds(pos) || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || !pos.closerThan(p.core, 64) || !level.mayInteract(owner, pos)) return null;
        if (!unclaimed(level, positions) || !(level.getBlockEntity(p.core) instanceof FactoriaCoreBlockEntity core)
                || !p.owner.equals(core.owner()) || !SettlementService.hiringOpen(core)) return null;
        var found = EasyNpcBridge.find(p.farmer, level);
        var id = new VisitorIdentity(p.farmer, p.owner, level.dimension().location().toString(), p.core);
        if (!found.ok() || found.handle() == null || !EasyNpcBridge.owned(id, level, found.handle())
                || EasyNpcBridge.entity(found.handle()) != mob) return null;
        try {
            var chest = SettlementService.farmChest(level, p.work, owner);
            return SettlementImmigration.owns(chest.getPersistentData(), p.farmer) ? new FieldAccess(mob, chest) : null;
        } catch (IllegalArgumentException unavailable) {
            return null;
        }
    }

    // Same unclaimed-only pilot as FreeFarmCounter. An incompatible FTB API grants no access.
    private static boolean unclaimed(ServerLevel level, BlockPos[] positions) {
        if (!ModList.get().isLoaded("ftbchunks")) return true;
        try {
            String prefix = "dev.ftb.mods.ftbchunks.api.";
            Object api = Class.forName(prefix+"FTBChunksAPI").getMethod("api").invoke(null);
            var type = Class.forName(prefix+"FTBChunksAPI$API");
            if (!(boolean) type.getMethod("isManagerLoaded").invoke(api)) return false;
            Object manager = type.getMethod("getManager").invoke(api);
            var key = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
            var getter = Class.forName(prefix+"ClaimedChunkManager").getMethod("getChunk", key);
            for (var pos : positions)
                if (getter.invoke(manager, key.getConstructor(Level.class, BlockPos.class).newInstance(level, pos)) != null)
                    return false;
            return true;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            return false;
        }
    }
}
