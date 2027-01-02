package frontier;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import org.jetbrains.annotations.Nullable;

/** Серверные действия планировщика рынка и подсветка выбранных/сохранённых зон. */
@EventBusSubscriber(modid = Frontier.MOD_ID)
public final class PlannerService {
    private record Session(ResourceKey<Level> dimension, BlockPos corePos, @Nullable BlockPos firstCorner) {}

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();

    private PlannerService() {}

    public static void clearSession(UUID playerId) {
        SESSIONS.remove(playerId);
    }

    static void clearCoreSessions(ResourceKey<Level> dimension, BlockPos corePos) {
        SESSIONS.entrySet().removeIf(entry -> entry.getValue().dimension().equals(dimension)
                && entry.getValue().corePos().equals(corePos));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        clearSession(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        clearSession(event.getEntity().getUUID());
    }

    public static InteractionResult useOnBlock(ServerLevel level, Player player, BlockPos clickedPos, boolean shift) {
        if (level.getBlockState(clickedPos).getBlock() instanceof FactoriaCoreBlock) {
            if (shift) clearZone(level, player, clickedPos);
            else bindCore(level, player, clickedPos);
        } else {
            selectCorner(level, player, clickedPos);
        }
        return InteractionResult.SUCCESS;
    }

    /** Sneak-use in the air after binding. Revalidate the server session and the building. */
    static void invite(ServerLevel level, net.minecraft.server.level.ServerPlayer player) {
        Session session=SESSIONS.get(player.getUUID());
        if (session==null || !session.dimension().equals(level.dimension()) || !level.hasChunkAt(session.corePos())
                || !(level.getBlockEntity(session.corePos()) instanceof FactoriaCoreBlockEntity core)) {
            message(player,"frontier.planner.no_core");
            return;
        }
        if (!core.canManage(player)) { message(player,"frontier.planner.denied"); return; }
        if (!core.isActivePost()) { message(player,"frontier.planner.unformed"); return; }
        VisitorLifecycle.manualTrader(player,level,core);
    }

    private static void bindCore(ServerLevel level, Player player, BlockPos corePos) {
        if (!(level.getBlockEntity(corePos) instanceof FactoriaCoreBlockEntity core)) {
            message(player, "frontier.planner.core_lost");
            return;
        }
        if (!core.canManage(player)) {
            message(player, "frontier.planner.denied");
            return;
        }
        if (!core.isFormed()) {
            message(player, "frontier.planner.unformed");
            return;
        }
        SESSIONS.put(player.getUUID(), new Session(level.dimension(), corePos.immutable(), null));
        message(player, "frontier.planner.bound");
        if (core.isActivePost()) player.displayClientMessage(
                Component.translatable("frontier.post.height",corePos.getY()-1),false);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, corePos.getX() + 0.5, corePos.getY() + 1.1,
                corePos.getZ() + 0.5, 10, 0.35, 0.35, 0.35, 0.0);
    }

    private static void clearZone(ServerLevel level, Player player, BlockPos corePos) {
        if (!(level.getBlockEntity(corePos) instanceof FactoriaCoreBlockEntity core)) {
            message(player, "frontier.planner.core_lost");
            return;
        }
        if (!core.canManage(player)) {
            message(player, "frontier.planner.denied");
            return;
        }
        if (core.marketZone() == null) {
            SESSIONS.remove(player.getUUID());
            message(player, "frontier.planner.no_zone");
            return;
        }
        core.setMarketZone(null);
        SESSIONS.remove(player.getUUID());
        message(player, "frontier.planner.cleared");
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, corePos.getX() + 0.5, corePos.getY() + 1.1,
                corePos.getZ() + 0.5, 6, 0.3, 0.3, 0.3, 0.0);
    }

    private static void selectCorner(ServerLevel level, Player player, BlockPos clickedPos) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null || !session.dimension().equals(level.dimension())) {
            if (session != null) SESSIONS.remove(player.getUUID());
            message(player, "frontier.planner.no_core");
            return;
        }
        BlockPos corePos = session.corePos();
        if (!level.hasChunkAt(corePos)) {
            reject(player, ZoneError.UNLOADED);
            return;
        }
        BlockState coreState = level.getBlockState(corePos);
        if (!(coreState.getBlock() instanceof FactoriaCoreBlock)
                || !(level.getBlockEntity(corePos) instanceof FactoriaCoreBlockEntity core)) {
            SESSIONS.remove(player.getUUID());
            message(player, "frontier.planner.core_lost");
            return;
        }
        if (!core.canManage(player)) {
            SESSIONS.remove(player.getUUID());
            message(player, "frontier.planner.denied");
            return;
        }
        if (!core.isFormed()) {
            message(player, "frontier.planner.unformed");
            return;
        }
        BlockPos corner = clickedPos.immutable();
        if (session.firstCorner() == null) {
            SESSIONS.put(player.getUUID(), new Session(session.dimension(), session.corePos(), corner));
            message(player, "frontier.planner.first_corner");
            level.sendParticles(ParticleTypes.END_ROD, corner.getX() + 0.5, corner.getY() + 1.05,
                    corner.getZ() + 0.5, 8, 0.15, 0.15, 0.15, 0.0);
            return;
        }
        BlockPos first = session.firstCorner();
        if (first.getY() != corner.getY()) {
            reject(player, ZoneError.DIFFERENT_Y);
            return;
        }
        try {
            MarketZone zone = MarketZone.fromCorners(first, corner, corePos);
            core.setMarketZone(zone);
            SESSIONS.put(player.getUUID(), new Session(session.dimension(), session.corePos(), null));
            player.displayClientMessage(Component.translatable("frontier.planner.saved", zone.width(), zone.depth()), true);
            if (core.isActivePost()) player.displayClientMessage(Component.translatable(
                    LandFoundation.firstVisit(level,core)?"frontier.post.invite":"frontier.post.boundary"),false);
            showSavedZone(level, zone);
        } catch (ZoneRejectedException rejected) {
            reject(player, rejected.error());
        }
    }

    private static void showSavedZone(ServerLevel level, MarketZone zone) {
        int[][] corners = {
                {zone.minX(), zone.minZ()}, {zone.maxX(), zone.minZ()},
                {zone.minX(), zone.maxZ()}, {zone.maxX(), zone.maxZ()}};
        for (int[] corner : corners) {
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, corner[0] + 0.5, zone.y() + 1.1, corner[1] + 0.5,
                    6, 0.2, 0.2, 0.2, 0.0);
            level.sendParticles(ParticleTypes.END_ROD, corner[0] + 0.5, zone.y() + 1.2, corner[1] + 0.5,
                    2, 0.0, 0.1, 0.0, 0.0);
        }
    }

    private static void reject(Player player, ZoneError error) {
        message(player, error.translationKey());
    }

    private static void message(Player player, String key) {
        player.displayClientMessage(Component.translatable(key), true);
    }
}
