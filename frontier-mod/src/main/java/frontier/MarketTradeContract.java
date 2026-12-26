package frontier;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Контракт события ON_TRADE Easy NPC для downstream #1052/#1189.
 *
 * <p>#1197 не регистрирует счётчик и не меняет Numismatics. Проверенные по байткоду кандидата
 * Easy NPC 7.20.0 факты: штатный листенер регистрируется через
 * {@code EasyNPCEventRegistry.registerActionEventListener(ActionEventListener)}; фильтр события —
 * {@code ActionContext.eventType() == ActionEventType.ON_TRADE}; полезная нагрузка доступна из
 * {@code onActionExecuted(EasyNPC<?>, ActionDataEntry, ActionContext)} и legacy-перегрузки.
 * Листенер вызывается на каждую исполненную запись действия и только если в пресете/оффере
 * настроено действие ON_TRADE; в колбэке нет идентификатора транзакции и стеков предметов.
 * В #1052 приём только offer-level marker с неизменным action UUID, единственным действием,
 * без общего ON_TRADE и автоматического reset. Учитывается очередное фактическое uses;
 * #1189 обязан задавать эти маркеры и конечные лоты. Crash-атомарность не заявляется.</p>
 */
public final class MarketTradeContract {
    public static final String EVENT_TYPE = "ON_TRADE";
    public static final String REGISTER_LISTENER = "EasyNPCEventRegistry.registerActionEventListener";
    public static final String UNREGISTER_LISTENER = "EasyNPCEventRegistry.unregisterActionEventListener";
    public static final String LISTENER_METHOD = "onActionExecuted(EasyNPC<?>, ActionDataEntry, ActionContext)";
    public static final String LEGACY_LISTENER_METHOD = "onActionExecuted(EasyNPC<?>, ServerPlayer, ActionDataEntry)";
    public static final String GLOBAL_ENTITY_UUID = "EasyNPC.getEntityUUID()";
    /** Единственная назначенная команда маркера завершённой сделки в действии CUSTOM ON_TRADE. */
    public static final String MARKER_COMMAND = "frontier:market_trade";
    public static final String OFFER_SOURCE_PREFIX = "easy_npc:trading_offer/";

    /** Снимок данных события; sourceId — только дискриминатор источника/слота, не номер сделки. */
    public record TradeSignal(UUID npcUuid, @Nullable UUID initiatorUuid, List<UUID> audienceUuids,
            @Nullable String sourceId, @Nullable UUID actionId, @Nullable String actionType, @Nullable String command) {
        public TradeSignal {
            Objects.requireNonNull(npcUuid, "npcUuid");
            audienceUuids = audienceUuids == null ? List.of() : List.copyOf(audienceUuids);
        }
    }

    /** Лот #1189: роль/пресет, слот оффера, цена в монетах Numismatics (не более 2 стопок), maxUses и остаток визита. */
    public record LotSpec(String role, String offerSlot, List<String> costItems, List<String> resultItems, int maxUses,
            int usesLeft) {
        public LotSpec {
            VisitorRules.roleKind(role);
            Objects.requireNonNull(offerSlot, "offerSlot");
            costItems = List.copyOf(costItems);
            resultItems = List.copyOf(resultItems);
            if (maxUses < 0 || usesLeft < 0 || usesLeft > maxUses) {
                throw new IllegalArgumentException("Некорректный остаток использований лота");
            }
        }
    }

    private MarketTradeContract() {}

    public static boolean isOnTradeEvent(@Nullable String eventType) {
        return EVENT_TYPE.equals(eventType);
    }
}
