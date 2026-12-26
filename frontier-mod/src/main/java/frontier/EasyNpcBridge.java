package frontier;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Необязательный мост к Easy NPC 7.20.0 через отражение: без жёсткой зависимости и без
 * загрузки классов мода, пока он не установлен. Любая ошибка API трактуется как недоступность
 * или отказ операции, но не как «сущность исчезла».
 */
public final class EasyNpcBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("frontier");
    private static final String HANDLER = "de.markusbordihn.easynpc.api.handler.EasyNPCEntityHandler";
    private static final String EASY_NPC = "de.markusbordihn.easynpc.entity.easynpc.EasyNPC";
    private static final String REMOVAL = "de.markusbordihn.easynpc.data.npc.NPCRemovalReason";
    private static final String EVENT_REGISTRY = "de.markusbordihn.easynpc.api.event.EasyNPCEventRegistry";
    private static final String ACTION_LISTENER = "de.markusbordihn.easynpc.api.event.ActionEventListener";
    private static final String ACTION_CONTEXT = "de.markusbordihn.easynpc.data.action.ActionContext";
    private static final String ACTION_EVENT_TYPE = "de.markusbordihn.easynpc.data.action.ActionEventType";
    private static final String ACTION_DATA_ENTRY = "de.markusbordihn.easynpc.data.action.ActionDataEntry";

    private static volatile @Nullable Api cachedApi;

    private EasyNpcBridge() {}

    public record Handle(UUID uuid, Object raw) {}

    /** ok=false означает ошибку вызова API; запись нельзя удалять по такому результату. */
    public record FindResult(boolean ok, @Nullable Handle handle) {
        public static FindResult error() { return new FindResult(false, null); }
        public static FindResult missing() { return new FindResult(true, null); }
        public static FindResult found(Handle handle) { return new FindResult(true, handle); }
    }

    public static IntegrationGate.Availability availability() {
        String easyVersion = modVersion(IntegrationGate.EASY_NPC_MOD_ID);
        String numismaticsVersion = modVersion(IntegrationGate.NUMISMATICS_MOD_ID);
        IntegrationGate.Availability gate = IntegrationGate.evaluate(easyVersion, numismaticsVersion);
        if (!gate.available()) return gate;
        try {
            api();
            return gate;
        } catch (Throwable error) {
            return new IntegrationGate.Availability(false, true, easyVersion, true, numismaticsVersion,
                    "easy_npc_api_mismatch: " + error.getClass().getSimpleName());
        }
    }

    public static FindResult find(UUID uuid, ServerLevel level) {
        Api api = apiOrNull();
        if (api == null) return FindResult.error();
        try {
            Object result = api.find.invoke(null, uuid, level);
            if (!(result instanceof Optional<?> optional)) return FindResult.error();
            if (optional.isEmpty()) return FindResult.missing();
            Object raw = optional.get();
            if (raw == null || !api.easyNpcClass.isInstance(raw)) return FindResult.error();
            return FindResult.found(new Handle(uuid, raw));
        } catch (Throwable error) {
            LOGGER.warn("Easy NPC find failed for {}: {}", uuid, error.toString());
            return FindResult.error();
        }
    }

    public static Optional<Handle> spawn(ResourceLocation preset, ServerLevel level, Vec3 position, UUID uuid) {
        Api api = apiOrNull();
        if (api == null) return Optional.empty();
        try {
            Object result = api.spawnFromPreset.invoke(null, preset, level, position, uuid, null);
            if (!(result instanceof Optional<?> optional) || optional.isEmpty()) return Optional.empty();
            Object raw = optional.get();
            if (raw == null || !api.easyNpcClass.isInstance(raw)) return Optional.empty();
            Object actualUuid = api.getEntityUuid.invoke(raw);
            if (!uuid.equals(actualUuid)) {
                LOGGER.warn("Easy NPC spawn UUID mismatch: expected {}, got {}", uuid, actualUuid);
                api.despawnRaw.invoke(null, raw, api.despawned);
                api.deleteUuid.invoke(null, uuid, level);
                return Optional.empty();
            }
            return Optional.of(new Handle(uuid, raw));
        } catch (Throwable error) {
            LOGGER.warn("Easy NPC spawn failed for preset {}: {}", preset, error.toString());
            return Optional.empty();
        }
    }

    /** Явный DESPAWNED, затем удаление сохранённой записи, чтобы NPC не вернулся при входе владельца. */
    public static boolean despawnAndDelete(Handle handle, ServerLevel level) {
        Api api = apiOrNull();
        if (api == null || handle == null) return false;
        try {
            Object despawned = api.despawnRaw.invoke(null, handle.raw(), api.despawned);
            if (!Boolean.TRUE.equals(despawned)
                    && !Boolean.TRUE.equals(api.despawnUuid.invoke(null, handle.uuid(), level, api.despawned))) {
                return false;
            }
        } catch (Throwable error) {
            LOGGER.warn("Easy NPC despawn failed for {}: {}", handle.uuid(), error.toString());
            return false;
        }
        try {
            api.deleteUuid.invoke(null, handle.uuid(), level);
        } catch (Throwable error) {
            LOGGER.warn("Easy NPC delete after despawn failed for {}: {}", handle.uuid(), error.toString());
        }
        return true;
    }

    public static boolean deleteSaved(UUID uuid, ServerLevel level) {
        Api api = apiOrNull();
        if (api == null || uuid == null) return false;
        try {
            api.deleteUuid.invoke(null, uuid, level);
            return true;
        } catch (Throwable error) {
            LOGGER.warn("Easy NPC delete failed for {}: {}", uuid, error.toString());
            return false;
        }
    }

    private static @Nullable Api apiOrNull() {
        Api api = cachedApi;
        if (api != null) return api;
        try {
            return api();
        } catch (Throwable error) {
            return null;
        }
    }

    private static Api api() throws ReflectiveOperationException {
        Api api = cachedApi;
        if (api != null) return api;
        synchronized (EasyNpcBridge.class) {
            api = cachedApi;
            if (api != null) return api;
            api = loadApi();
            cachedApi = api;
            return api;
        }
    }

    private static Api loadApi() throws ReflectiveOperationException {
        ClassLoader loader = EasyNpcBridge.class.getClassLoader();
        Class<?> handler = Class.forName(HANDLER, false, loader);
        Class<?> easyNpc = Class.forName(EASY_NPC, false, loader);
        Class<?> removal = Class.forName(REMOVAL, false, loader);
        Class<?> registry = Class.forName(EVENT_REGISTRY, false, loader);
        Class<?> listener = Class.forName(ACTION_LISTENER, false, loader);
        Class<?> context = Class.forName(ACTION_CONTEXT, false, loader);
        Class<?> eventType = Class.forName(ACTION_EVENT_TYPE, false, loader);
        Class<?> actionData = Class.forName(ACTION_DATA_ENTRY, false, loader);

        Object despawned = Enum.valueOf(removal.asSubclass(Enum.class), "DESPAWNED");
        if (!"ON_TRADE".equals(Enum.valueOf(eventType.asSubclass(Enum.class), "ON_TRADE").toString())) {
            throw new NoSuchFieldException("ActionEventType.ON_TRADE");
        }

        Method find = handler.getMethod("find", UUID.class, ServerLevel.class);
        Method spawn = handler.getMethod("spawnFromPreset", ResourceLocation.class, ServerLevel.class, Vec3.class,
                UUID.class, ServerPlayer.class);
        Method despawnRaw = handler.getMethod("despawn", easyNpc, removal);
        Method despawnUuid = handler.getMethod("despawn", UUID.class, ServerLevel.class, removal);
        Method deleteUuid = handler.getMethod("delete", UUID.class, ServerLevel.class);
        Method getEntityUuid = easyNpc.getMethod("getEntityUUID");

        // Контрактный минимум ON_TRADE для #1052 проверяется при включении интеграции, счётчик не регистрируется.
        registry.getMethod("registerActionEventListener", listener);
        registry.getMethod("unregisterActionEventListener", listener);
        listener.getMethod("onActionExecuted", easyNpc, ServerPlayer.class, actionData);
        listener.getMethod("onActionExecuted", easyNpc, actionData, context);
        context.getMethod("eventType");
        context.getMethod("initiator");
        context.getMethod("audience");
        context.getMethod("sourceId");
        actionData.getMethod("id");
        actionData.getMethod("actionDataType");
        actionData.getMethod("command");

        return new Api(handler, easyNpc, find, spawn, despawnRaw, despawnUuid, deleteUuid, getEntityUuid, despawned);
    }

    private static @Nullable String modVersion(String modId) {
        try {
            ModList mods = ModList.get();
            if (mods == null || !mods.isLoaded(modId)) return null;
            String version = mods.getModContainerById(modId)
                    .map(container -> container.getModInfo().getVersion().toString()).orElse(null);
            return version == null || version.isBlank() ? null : version;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private record Api(Class<?> handlerClass, Class<?> easyNpcClass, Method find, Method spawnFromPreset,
            Method despawnRaw, Method despawnUuid, Method deleteUuid, Method getEntityUuid, Object despawned) {}
}
