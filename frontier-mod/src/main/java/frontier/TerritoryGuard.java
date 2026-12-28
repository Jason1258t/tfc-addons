package frontier;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Land use is additional to the real player's access and to the existing settlement contracts. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class TerritoryGuard {
    private TerritoryGuard() {}

    static void check(ServerLevel level,Collection<BlockPos> cells,boolean newUse) {
        var survey=LandSurvey.get(level);
        var roster=SettlementRoster.get(level);
        var stalls=MarketStallRegistry.get(level);
        var zones=MarketZoneRegistry.get(level);
        if (roster.quarantined()) throw new IllegalStateException("Нет достоверной переписи");
        for (var p:cells) {
            var f=survey.at(p);
            if (f!=null) throw new IllegalArgumentException("Обнаруженный объект · "+p.toShortString()+" · "+f.describe());
            if (newUse && (roster.claimed(p.asLong()) || stalls.claimAt(p)!=null))
                throw new IllegalArgumentException("Занятая точка поселения · "+p.toShortString());
            if (newUse && zones.protectedAt(p))
                throw new IllegalArgumentException("Проход рынка · "+p.toShortString());
        }
    }

    static void storage(ServerPlayer actor,UUID town,BlockPos pos,boolean apply) {
        var l=actor.serverLevel();
        for (var p:List.of(pos.below(),pos,pos.above())) {
            if (!l.hasChunkAt(p) || !l.mayInteract(actor,p) || SowingJob.reserved(l,p))
                throw new IllegalArgumentException("Место недоступно или занято сеялкой · "+p.toShortString());
        }
        if (!CourierAccess.permitted(l,actor,new BlockPos[]{pos.below(),pos,pos.above()}))
            throw new IllegalArgumentException("Нет доступа к площадке склада");
        Territory.get(l).chest(town,actor.getUUID(),pos,apply);
    }
    static boolean stores(ServerPlayer actor,CourierAccess.Binding b,boolean apply) {
        try {
            storage(actor,b.town(),b.source(),false);
            storage(actor,b.town(),b.receiver(),apply);
            return true;
        } catch (IllegalStateException|IllegalArgumentException denied) { return false; }
    }

    static void active(FieldAccess.Plot p,ServerLevel level) {
        if (Territory.get(level).field(p.town(),p.owner(),p.farmer(),List.of(p.soil()),null,false)==null)
            throw new IllegalStateException("Требуется сверка поля · "+p.soil().toShortString());
    }

    // Only storage blocks. Do not intercept planting, hoeing, harvesting, or the farmer's adapters.
    @SubscribeEvent public static void place(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer actor) || !(event.getLevel() instanceof ServerLevel l)) return;
        var block=event.getPlacedBlock().getBlock();
        if (!(block instanceof ChestBlock || block instanceof BarrelBlock)) return;
        try {
            for (var pos:List.of(event.getPos(),event.getPos().below(),event.getPos().above())) {
                var claim=Territory.get(l).at(pos);
                if (claim!=null && (claim.kind()!=Territory.Kind.STORAGE || !claim.owner().equals(actor.getUUID())
                        || claim.state()!=Territory.State.ACTIVE) || SowingJob.reserved(l,pos))
                    throw new IllegalArgumentException("Земля занята · "+pos.toShortString());
                var found=LandSurvey.get(l).at(pos);
                if (found!=null && found.use()==LandSurvey.Use.FIELD)
                    throw new IllegalArgumentException("Обнаруженное поле · "+pos.toShortString());
            }
        } catch (IllegalStateException|IllegalArgumentException denied) {
            event.setCanceled(true);
            actor.displayClientMessage(Component.literal(denied.getMessage()),true);
        }
    }
}
