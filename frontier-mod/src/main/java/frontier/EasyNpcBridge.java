package frontier;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.Entity;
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

    private static final String MANAGER = "de.markusbordihn.easynpc.entity.NPCEntityManager";
    private static final String METADATA = "de.markusbordihn.easynpc.data.npc.NPCEntityMetadata";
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

    /** Проверяем оба источника до import, который способен изменить существующий UUID. */
    public static boolean fresh(VisitorIdentity id, ServerLevel level) {
        Api api = apiOrNull();
        if (api == null || !id.dimension().equals(level.dimension().location().toString())) return false;
        try {
            return level.getEntity(id.npc()) == null
                    && Boolean.FALSE.equals(api.isLoaded.invoke(null, id.npc()))
                    && Boolean.FALSE.equals(api.isDeleted.invoke(null, id.npc()))
                    && ((Optional<?>) api.metadata.invoke(null, id.npc())).isEmpty();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            return false;
        }
    }

    public static Optional<Handle> spawn(ResourceLocation preset, ServerLevel level, Vec3 position, VisitorIdentity id) {
        Api api = apiOrNull();
        if (api == null || !fresh(id, level)) return Optional.empty();
        if (level.getServer().getResourceManager().getResource(preset).isEmpty()) return Optional.empty();
        try {
            ServerPlayer owner = level.getServer().getPlayerList().getPlayer(id.owner());
            Object result = api.spawnFromPreset.invoke(null, preset, level, position, id.npc(), owner, id.marker());
            if (!(result instanceof Optional<?> optional) || optional.isEmpty()) return Optional.empty();
            Object raw = optional.get();
            if (!ownedLive(api, id, level, raw)) {
                LOGGER.warn("Easy NPC spawn identity mismatch for {}; no unverified deletion", id.npc());
                return Optional.empty();
            }
            Object navigation = api.navigation.invoke(raw);
            if (navigation == null) return Optional.empty();
            api.setHome.invoke(navigation, BlockPos.containing(position));
            return Optional.of(new Handle(id.npc(), raw));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            LOGGER.warn("Easy NPC spawn failed for preset {}: {}", preset, error.toString());
            return Optional.empty();
        }
    }

    public static boolean owned(VisitorIdentity id, ServerLevel level, Handle handle) {
        Api api = apiOrNull();
        if (api == null || handle == null) return false;
        try {
            return ownedLive(api, id, level, handle.raw());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            return false;
        }
    }

    private static boolean ownedLive(Api api, VisitorIdentity id, ServerLevel level, Object raw)
            throws ReflectiveOperationException {
        if (raw == null || !api.easyNpcClass.isInstance(raw)) return false;
        if (!(api.getEntity.invoke(raw) instanceof Entity entity) || entity.level() != level || entity.isRemoved()) return false;
        Object uuid = api.getEntityUuid.invoke(raw), marker = api.customIdentifier.invoke(raw);
        return uuid instanceof UUID actual && marker instanceof ResourceLocation location
                && id.matches(actual, location, level.dimension().location().toString());
    }

    private static boolean ownedSaved(Api api, VisitorIdentity id) throws ReflectiveOperationException {
        Object result = api.metadata.invoke(null, id.npc());
        if (!(result instanceof Optional<?> metadata) || metadata.isEmpty()) return false;
        Object entry = metadata.get();
        Object marker = api.metadataMarker.invoke(entry), dimension = api.metadataDimension.invoke(entry);
        return marker instanceof ResourceLocation location && dimension instanceof String name
                && id.matches(id.npc(), location, name);
    }

    /** Не удаляем по одному UUID. DESPAWNED сохраняется, delete должен дать подтверждённый tombstone. */
    public static boolean retire(VisitorIdentity id, ServerLevel level) {
        Api api = apiOrNull();
        if (api == null || !id.dimension().equals(level.dimension().location().toString())) return false;
        try {
            FindResult found = find(id.npc(), level);
            if (!found.ok()) return false;
            if (found.handle() != null) {
                if (!ownedLive(api, id, level, found.handle().raw())) return false;
                if (!Boolean.TRUE.equals(api.despawnRaw.invoke(null, found.handle().raw(), api.despawned))) return false;
                // После DESPAWNED должны читаться точные marker/dimension, а не угадываться по UUID.
                if (!ownedSaved(api, id)) return false;
            } else {
                // isLoaded включает другие измерения: не трогаем чужую живую сущность.
                if (Boolean.TRUE.equals(api.isLoaded.invoke(null, id.npc()))) return false;
                if (Boolean.TRUE.equals(api.isDeleted.invoke(null, id.npc()))) return true;
                if (!ownedSaved(api, id)) return false;
            }
            return Boolean.TRUE.equals(api.deleteUuid.invoke(null, id.npc(), level))
                    && Boolean.TRUE.equals(api.isDeleted.invoke(null, id.npc()));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            LOGGER.warn("Easy NPC retire held for {}: {}", id.npc(), error.toString());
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
        Class<?> manager = Class.forName(MANAGER, false, loader);
        Class<?> metadataClass = Class.forName(METADATA, false, loader);
        Class<?> navigationClass = Class.forName("de.markusbordihn.easynpc.entity.easynpc.data.NavigationDataCapable", false, loader);

        Object despawned = Enum.valueOf(removal.asSubclass(Enum.class), "DESPAWNED");
        if (!"ON_TRADE".equals(Enum.valueOf(eventType.asSubclass(Enum.class), "ON_TRADE").toString())) {
            throw new NoSuchFieldException("ActionEventType.ON_TRADE");
        }

        Method find = handler.getMethod("find", UUID.class, ServerLevel.class);
        Method spawn = handler.getMethod("spawnFromPreset", ResourceLocation.class, ServerLevel.class, Vec3.class,
                UUID.class, ServerPlayer.class, ResourceLocation.class);
        Method despawnRaw = handler.getMethod("despawn", easyNpc, removal);
        Method deleteUuid = handler.getMethod("delete", UUID.class, ServerLevel.class);
        Method getEntityUuid = easyNpc.getMethod("getEntityUUID");
        Method getEntity = easyNpc.getMethod("getEntity");
        Method customIdentifier = easyNpc.getMethod("getCustomNPCIdentifier");
        Method metadata = manager.getMethod("getMetadata", UUID.class);
        Method isDeleted = manager.getMethod("isNPCDeleted", UUID.class);
        Method isLoaded = handler.getMethod("isLoaded", UUID.class);
        Method metadataMarker = metadataClass.getMethod("customIdentifier");
        Method metadataDimension = metadataClass.getMethod("dimension");
        Method navigation = easyNpc.getMethod("getEasyNPCNavigationData");
        Method setHome = navigationClass.getMethod("setHomePosition", BlockPos.class);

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

        return new Api(easyNpc, find, spawn, despawnRaw, deleteUuid, getEntityUuid, getEntity, customIdentifier, metadata, isDeleted, isLoaded, metadataMarker, metadataDimension, navigation, setHome, despawned);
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

    private record Api(Class<?> easyNpcClass, Method find, Method spawnFromPreset,
            Method despawnRaw, Method deleteUuid, Method getEntityUuid, Method getEntity, Method customIdentifier,
            Method metadata, Method isDeleted, Method isLoaded, Method metadataMarker, Method metadataDimension, Method navigation, Method setHome, Object despawned) {}
}
