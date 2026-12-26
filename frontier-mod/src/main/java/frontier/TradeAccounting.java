package frontier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Строгий контракт учёта завершённых сделок по ON_TRADE Easy NPC 7.20.0.
 *
 * <p>У события нет идентификатора транзакции. Принимается ровно один marker CUSTOM
 * на индексированном offer-level пути, без общего ON_TRADE и без других действий этого лота.
 * Наблюдаемый счётчик использований оффера сохраняется вместе с оборотом; без reset, gap или replay.
 * Это не доказательство атомарности независимых сохранений NPC и ядра при аварии.</p>
 */
public final class TradeAccounting {
    public enum MarkerPath { OFFER, INVALID }

    public enum RejectReason {
        OK, PLAYER_INVALID, NPC_OFFLINE, NPC_IDENTITY, NO_CLAIM, WRONG_DIMENSION, NO_CORE, WRONG_CORE,
        NOT_OWNED, NOT_FORMED, NO_ZONE, STALL_OUTSIDE, STALL_INVALID, NO_VISIT, VISIT_MISMATCH,
        VISIT_RETIRED, NOT_ACTIVE, NOT_TRADER, VISIT_EXPIRED
    }

    /** Данные записи действия, достаточные для проверки маркера без классов Easy NPC. */
    public record ActionView(@Nullable UUID id, @Nullable String actionType, @Nullable String command,
            boolean hasConditions) {}

    /** Снимок ON_TRADE-действий NPC и действий офферов из текущего пресета/сущности. */
    public record ConfigView(List<ActionView> eventActions, Map<Integer, List<ActionView>> offerActions) {
        public ConfigView {
            eventActions = clean(eventActions);
            Map<Integer, List<ActionView>> offers = new HashMap<>();
            if (offerActions != null) {
                for (Map.Entry<Integer, List<ActionView>> entry : offerActions.entrySet()) {
                    if (entry.getKey() == null) continue;
                    offers.put(entry.getKey(), clean(entry.getValue()));
                }
            }
            offerActions = Map.copyOf(offers);
        }

        private static List<ActionView> clean(@Nullable List<ActionView> actions) {
            if (actions == null) return List.of();
            return actions.stream().filter(Objects::nonNull).toList();
        }
    }

    public record ConfigDecision(MarkerPath path, @Nullable UUID markerId, @Nullable Integer offerIndex) {
        private static ConfigDecision invalid() {
            return new ConfigDecision(MarkerPath.INVALID, null, null);
        }

        public boolean accepted() {
            return path != MarkerPath.INVALID;
        }
    }

    public record StallClaimFacts(long corePos, UUID owner, UUID npc, long stallPos, String dimension) {}

    public record ActiveVisitFacts(UUID npc, @Nullable String role, long since, long leaveAt, long stallPos) {
        public static final long NO_STALL = Long.MIN_VALUE;
    }

    public record CoreFacts(@Nullable UUID owner, @Nullable String dimension, long corePos, boolean formed,
            boolean zoneActive, boolean zoneContainsStall, List<ActiveVisitFacts> activeNpcs) {
        public CoreFacts {
            activeNpcs = activeNpcs == null ? List.of()
                    : activeNpcs.stream().filter(Objects::nonNull).toList();
        }
    }

    public record RecoveryFacts(UUID npc, UUID owner, String dimension, long corePos, long stallPos,
            boolean retiring) {}

    /** Фактическое состояние сервера для проверки «строго активного торговца». */
    public record TraderFacts(@Nullable UUID initiator, boolean initiatorSameLevel, @Nullable String levelDimension,
            UUID npcUuidActual, @Nullable String npcMarkerActual, @Nullable String npcDimensionActual,
            boolean npcAliveAndInLevel, @Nullable String expectedMarker, @Nullable StallClaimFacts claim,
            @Nullable CoreFacts core, @Nullable RecoveryFacts recovery, boolean stallBlockValid, long now) {}

    private TradeAccounting() {}

    public static boolean isExactMarker(@Nullable ActionView action) {
        return action != null && action.id() != null
                && "CUSTOM".equals(action.actionType())
                && MarketTradeContract.MARKER_COMMAND.equals(action.command())
                && !action.hasConditions();
    }

    public static final int MAX_OFFERS = 32;

    /** Exact per-offer marker only; no event actions or deferred/mixed offer action sequences. */
    public static ConfigDecision verifyConfig(@Nullable ConfigView config, @Nullable String sourceId,
            @Nullable UUID callbackActionId) {
        if (config == null || callbackActionId == null || !config.eventActions().isEmpty()) return ConfigDecision.invalid();
        Integer index = parseOfferIndex(sourceId);
        if (index == null || index >= MAX_OFFERS) return ConfigDecision.invalid();
        List<ActionView> actions = config.offerActions().get(index);
        if (actions == null || actions.size() != 1 || !isExactMarker(actions.getFirst())) return ConfigDecision.invalid();
        ActionView marker = actions.getFirst();
        return marker.id().equals(callbackActionId)
                ? new ConfigDecision(MarkerPath.OFFER, marker.id(), index) : ConfigDecision.invalid();
    }

    /** Use count is an observed monotonic offer counter, NOT a transaction id. Reject gaps/replay/reset. */
    public record OfferReceipt(UUID action, int uses) {}
    public static boolean acceptsUse(@Nullable OfferReceipt prior, UUID action, int uses) {
        if (action == null || uses <= 0) return false;
        if (prior == null) return uses == 1;
        return prior.action().equals(action) && (long) prior.uses() + 1 == uses;
    }

    /** {@code easy_npc:trading_offer/<index>} — только точный канонический неотрицательный index. */
    public static @Nullable Integer parseOfferIndex(@Nullable String sourceId) {
        if (sourceId == null || !sourceId.startsWith(MarketTradeContract.OFFER_SOURCE_PREFIX)) return null;
        String suffix = sourceId.substring(MarketTradeContract.OFFER_SOURCE_PREFIX.length());
        if (!suffix.matches("0|[1-9][0-9]*")) return null;
        try {
            int index = Integer.parseInt(suffix);
            return Integer.toString(index).equals(suffix) ? index : null;
        } catch (NumberFormatException error) {
            return null;
        }
    }

    public static RejectReason validateTrader(@Nullable TraderFacts facts) {
        if (facts == null || facts.initiator() == null || !facts.initiatorSameLevel()) return RejectReason.PLAYER_INVALID;
        String levelDimension = facts.levelDimension();
        if (levelDimension == null) return RejectReason.WRONG_DIMENSION;
        if (!facts.npcAliveAndInLevel()) return RejectReason.NPC_OFFLINE;
        if (facts.npcDimensionActual() == null || !facts.npcDimensionActual().equals(levelDimension)) {
            return RejectReason.NPC_OFFLINE;
        }
        StallClaimFacts claim = facts.claim();
        if (claim == null) return RejectReason.NO_CLAIM;
        if (claim.dimension() == null || !claim.dimension().equals(levelDimension)) return RejectReason.WRONG_DIMENSION;
        if (!claim.npc().equals(facts.npcUuidActual())) return RejectReason.NPC_IDENTITY;
        if (facts.expectedMarker() == null || !facts.expectedMarker().equals(facts.npcMarkerActual())) {
            return RejectReason.NPC_IDENTITY;
        }
        CoreFacts core = facts.core();
        if (core == null) return RejectReason.NO_CORE;
        if (core.dimension() == null || !core.dimension().equals(levelDimension)) return RejectReason.WRONG_DIMENSION;
        if (core.corePos() != claim.corePos()) return RejectReason.WRONG_CORE;
        if (core.owner() == null || !core.owner().equals(claim.owner())) return RejectReason.NOT_OWNED;
        if (!core.formed()) return RejectReason.NOT_FORMED;
        if (!core.zoneActive()) return RejectReason.NO_ZONE;
        if (!core.zoneContainsStall()) return RejectReason.STALL_OUTSIDE;
        if (!facts.stallBlockValid()) return RejectReason.STALL_INVALID;

        RecoveryFacts visit = facts.recovery();
        if (visit == null) return RejectReason.NO_VISIT;
        if (!visit.npc().equals(claim.npc()) || !visit.owner().equals(claim.owner())
                || !visit.dimension().equals(claim.dimension()) || visit.corePos() != claim.corePos()
                || visit.stallPos() == ActiveVisitFacts.NO_STALL || visit.stallPos() != claim.stallPos()) {
            return RejectReason.VISIT_MISMATCH;
        }
        if (visit.retiring()) return RejectReason.VISIT_RETIRED;

        List<ActiveVisitFacts> activeMatches = new ArrayList<>();
        for (ActiveVisitFacts active : core.activeNpcs()) {
            if (active.npc().equals(claim.npc())) activeMatches.add(active);
        }
        if (activeMatches.isEmpty()) return RejectReason.NOT_ACTIVE;
        if (activeMatches.size() != 1) return RejectReason.VISIT_MISMATCH;
        ActiveVisitFacts active = activeMatches.get(0);
        if (active.role() == null || !VisitorRules.isTrader(active.role()) || VisitorRules.isGuest(active.role())) {
            return RejectReason.NOT_TRADER;
        }
        if (active.stallPos() == ActiveVisitFacts.NO_STALL || active.stallPos() != claim.stallPos()) {
            return RejectReason.VISIT_MISMATCH;
        }
        if (active.since() < 0 || facts.now() < active.since()) return RejectReason.VISIT_MISMATCH;
        if (facts.now() >= active.leaveAt()) return RejectReason.VISIT_EXPIRED;
        return RejectReason.OK;
    }

}
