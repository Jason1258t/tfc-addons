package frontier;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private static final String ACTION_DATA_SET = "de.markusbordihn.easynpc.data.action.ActionDataSet";
    private static final String ACTION_EVENT_SET = "de.markusbordihn.easynpc.data.action.ActionEventSet";
    private static final String ACTION_EVENT_DATA = "de.markusbordihn.easynpc.entity.easynpc.data.ActionEventDataCapable";
    private static final String ACTION_DATA_TYPE = "de.markusbordihn.easynpc.data.action.ActionDataType";
    private static final String CONDITION_DATA_SET = "de.markusbordihn.easynpc.data.condition.ConditionDataSet";
    private static final String TRADING_DATA = "de.markusbordihn.easynpc.entity.easynpc.data.TradingDataCapable";
    private static final String TRADING_DATA_SET = "de.markusbordihn.easynpc.data.trading.TradingDataSet";
    private static final String ACTION_REGISTRY = "de.markusbordihn.easynpc.api.action.ActionRegistry";
    private static final String CUSTOM_ACTION_EXECUTOR = "de.markusbordihn.easynpc.api.action.CustomActionExecutor";

    private static final String MANAGER = "de.markusbordihn.easynpc.entity.NPCEntityManager";
    private static final String METADATA = "de.markusbordihn.easynpc.data.npc.NPCEntityMetadata";
    private static volatile @Nullable Api cachedApi;
    private static volatile @Nullable Object tradeListener;
    private static volatile Object markerExecutor;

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
            if (preset.equals(SettlementService.APPLICANT))
                ResidentClothes.wear(entity(new Handle(id.npc(),raw)),"applicant");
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

    /** Live Minecraft entity of a found handle; callers still have to prove ownership with {@link #owned}. */
    public static @Nullable Entity entity(Handle handle) {
        Api api = apiOrNull();
        if (api == null || handle == null) return null;
        try {
            return api.getEntity.invoke(handle.raw()) instanceof Entity entity ? entity : null;
        } catch (ReflectiveOperationException | RuntimeException error) {
            return null;
        }
    }

    /** Change home only for an identified, loaded Frontier NPC in this exact dimension. */
    public static boolean changeHome(VisitorIdentity id, ServerLevel level, BlockPos home) {
        Api api=apiOrNull(); if(api==null||!level.getServer().isSameThread())return false;
        try { var found=find(id.npc(),level); if(!found.ok()||found.handle()==null||!ownedLive(api,id,level,found.handle().raw()))return false;
            Object navigation=api.navigation.invoke(found.handle().raw());if(navigation==null)return false;
            api.setHome.invoke(navigation,home);return true;
        } catch(ReflectiveOperationException|LinkageError|RuntimeException error){return false;}
    }

    public enum RoutineMotion { ARRIVED, MOVING, IDLE, MISSING, UNAVAILABLE, UNREACHABLE }
    private record GroundAgent(Object raw,net.minecraft.world.entity.Mob mob,net.minecraft.world.entity.ai.navigation.GroundPathNavigation navigation) {}
    private static final ResourceLocation ROUTINE_OBJECTIVE=ResourceLocation.parse("frontier:resident_route");
    private static volatile Object routineFactory;
    private static final String OBJ_PREFIX="de.markusbordihn.easynpc.";
    private static boolean hired(VisitorIdentity id,ServerLevel level){var roster=SettlementRoster.get(level);if(roster.quarantined())return false;var town=roster.town(id.core().asLong());if(town==null||!town.owner().equals(id.owner()))return false;var r=town.resident(id.npc());return r!=null&&r.phase()==SettlementRoster.Phase.HIRED;}
    private static boolean factoryCompatible(Object raw) {
        try {
            Api api = apiOrNull();
            if (api == null || !(api.getEntity.invoke(raw) instanceof net.minecraft.world.entity.Mob mob)
                    || !(mob.level() instanceof ServerLevel level)) return false;
            var roster = SettlementRoster.get(level);
            var town = roster.townOf(mob.getUUID());
            if (roster.quarantined() || town == null) return false;
            var id = new VisitorIdentity(mob.getUUID(), town.owner(), level.dimension().location().toString(),
                    BlockPos.of(town.core()));
            if (!hired(id, level)) {
                var person = town.residence(id.npc());
                if (person == null || person.form() != SettlementResidency.Form.PRIVATE
                        || !PrivatePayroll.logistics(person.profession())
                        || !keeperTravelling(level, id.npc())) return false;
            }
            return ownedLive(api, id, level, raw);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    private static boolean keeperTravelling(ServerLevel level, UUID npc) {
        return CourierJob.active(level,npc) || KeeperLunch.walking(level,npc);
    }

    // Stationary job-seeker presets require an Easy NPC travel objective even for a custom MOVE goal.
    static boolean enableSurveyTravel(VisitorIdentity id, ServerLevel level, net.minecraft.world.entity.Mob mob) {
        try {
            var agent=groundAgent(id,level);
            return agent!=null && agent.mob==mob && hired(id,level)
                    && (LandDevelopment.pending(level,id.npc()) || WarehouseVisit.pending(level,id.npc()))
                    && enableRoutine(agent);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    static boolean enableCourierTravel(VisitorIdentity id, ServerLevel level, net.minecraft.world.entity.Mob mob) {
        try {
            var agent = groundAgent(id, level);
            return agent != null && agent.mob == mob && keeperTravelling(level, id.npc()) && enableRoutine(agent);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }
    /** Official EasyNPC extension: a travel-capable but never-running goal, so VillagerBase.travel delegates to real movement. */
    private static synchronized boolean registerRoutineObjective() throws ReflectiveOperationException {
        ClassLoader loader=EasyNpcBridge.class.getClassLoader();Class<?> registry=Class.forName(OBJ_PREFIX+"api.objective.EasyNPCObjectiveRegistry",false,loader),factory=Class.forName(OBJ_PREFIX+"data.objective.ObjectiveGoalFactory",false,loader);
        Method get=registry.getMethod("get",ResourceLocation.class);if(routineFactory!=null)return get.invoke(null,ROUTINE_OBJECTIVE)==routineFactory;
        if(Boolean.TRUE.equals(registry.getMethod("isRegistered",ResourceLocation.class).invoke(null,ROUTINE_OBJECTIVE)))return false;
        Object created=Proxy.newProxyInstance(loader,new Class<?>[]{factory},(proxy,method,args)->switch(method.getName()){
            case "hasTravelObjective" -> true;case "getDefaultPriority" -> 20;
            case "isCompatible" -> args!=null&&args.length==1&&factoryCompatible(args[0]);
            case "createGoal" -> args!=null&&args.length==2&&factoryCompatible(args[1])?new net.minecraft.world.entity.ai.goal.Goal(){@Override public boolean canUse(){return false;}}:null;
            case "createTarget" -> null;default -> objectMethod(proxy,method,args);
        });
        registry.getMethod("register",ResourceLocation.class,factory).invoke(null,ROUTINE_OBJECTIVE,created);if(get.invoke(null,ROUTINE_OBJECTIVE)!=created)return false;routineFactory=created;return true;
    }
    private record ObjectiveAccess(Object capability,Class<?> capClass,Class<?> entryClass,@Nullable Object entry){}
    private static ObjectiveAccess objective(GroundAgent a) throws ReflectiveOperationException {
        Api api=apiOrNull();ClassLoader loader=EasyNpcBridge.class.getClassLoader();Class<?> cap=Class.forName(OBJ_PREFIX+"entity.easynpc.data.ObjectiveDataCapable",false,loader),entryClass=Class.forName(OBJ_PREFIX+"data.objective.ObjectiveDataEntry",false,loader),setClass=Class.forName(OBJ_PREFIX+"data.objective.ObjectiveDataSet",false,loader);
        Object capability=api.easyNpcClass.getMethod("getEasyNPCObjectiveData").invoke(a.raw);if(capability==null)throw new IllegalStateException("missing objective capability");Object set=cap.getMethod("getObjectiveDataSet").invoke(capability);
        var entries=(java.util.Set<?>)setClass.getMethod("getObjectives").invoke(set);Object found=null;for(Object e:entries)if(ROUTINE_OBJECTIVE.equals(entryClass.getMethod("getCustomObjectiveId").invoke(e))){if(found!=null)throw new IllegalStateException("duplicate resident objective");found=e;}return new ObjectiveAccess(capability,cap,entryClass,found);
    }
    private static boolean enableRoutine(GroundAgent a) throws ReflectiveOperationException {
        if(!registerRoutineObjective())return false;var access=objective(a);if(access.entry==null){Object entry=access.entryClass.getConstructor(ResourceLocation.class).newInstance(ROUTINE_OBJECTIVE);access.capClass.getMethod("addOrUpdateCustomObjective",access.entryClass).invoke(access.capability,entry);access=objective(a);}if(access.entry==null)return false;
        return Boolean.TRUE.equals(access.capClass.getMethod("hasTravelTargetObjectives").invoke(access.capability));
    }
    private static void disableRoutine(GroundAgent a) throws ReflectiveOperationException {var access=objective(a);if(access.entry!=null)access.capClass.getMethod("removeCustomObjective",access.entryClass).invoke(access.capability,access.entry);}
    public static void deactivateRoutine(VisitorIdentity id,ServerLevel level){try{var a=groundAgent(id,level);if(a!=null)disableRoutine(a);}catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){}}

    private static @Nullable GroundAgent groundAgent(VisitorIdentity id,ServerLevel level) throws ReflectiveOperationException {
        Api api=apiOrNull();if(api==null||!level.getServer().isSameThread())return null;
        var found=find(id.npc(),level);if(!found.ok()||found.handle()==null||!ownedLive(api,id,level,found.handle().raw()))return null;
        Object raw=found.handle().raw(), navigation=api.navigation.invoke(raw);
        if(!(api.getEntity.invoke(raw) instanceof net.minecraft.world.entity.Mob mob)||navigation==null||!mob.isAlive())return null;
        Class<?> navClass=Class.forName("de.markusbordihn.easynpc.entity.easynpc.data.NavigationDataCapable",false,EasyNpcBridge.class.getClassLoader());
        Object actual=navClass.getMethod("getGroundPathNavigation").invoke(navigation);
        if(!(actual instanceof net.minecraft.world.entity.ai.navigation.GroundPathNavigation ground)||ground!=mob.getNavigation())return null;
        return new GroundAgent(raw,mob,ground);
    }
    /** A transient service goal on the authenticated Easy NPC. Reuse it for the return leg. */
    public static Optional<PostRoute> walkPost(VisitorIdentity id, ServerLevel level, BlockPos feet, int dwell) {
        try {
            var agent = groundAgent(id, level);
            if (agent == null) return Optional.empty();
            var selector = agent.mob.goalSelector;
            for (var wrapped : selector.getAvailableGoals()) {
                if (wrapped.getGoal() instanceof PostRoute route)
                    return route.request(feet, dwell) ? Optional.of(route) : Optional.empty();
            }
            var route = new PostRoute(level, agent.mob, id.core());
            if (!route.request(feet, dwell)) return Optional.empty();
            selector.addGoal(0, route);
            return Optional.of(route);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            LOGGER.warn("Post walk unavailable for {}: {}", id.npc(), error.toString());
            return Optional.empty();
        }
    }

    public static RoutineMotion observeRoutine(VisitorIdentity id,ServerLevel level,BlockPos target){
        return observeRoutine(id,level,target,false);
    }

    // A reloaded stationary cook can be suspended on the pot lip. Vanilla ground navigation
    // refuses even to search from there. Allow a short physics window before spending a retry.
    private static final Map<Entity,Long> LANDING=new java.util.WeakHashMap<>();
    static RoutineMotion observeRoutine(VisitorIdentity id,ServerLevel level,BlockPos target,boolean needsGround){
        return observeRoutine(id,level,target,needsGround,null);
    }
    static RoutineMotion observeRoutine(VisitorIdentity id,ServerLevel level,BlockPos target,boolean needsGround,
                                        @Nullable BlockPos wheel){
        try { if(!hired(id,level))return RoutineMotion.MISSING;var a=groundAgent(id,level);if(a==null)return RoutineMotion.MISSING;
            if(needsGround && !a.mob.onGround() && !a.mob.isInLiquid() && a.navigation.isDone()){
                long now=level.getGameTime();
                if(now<LANDING.computeIfAbsent(a.mob,ignored->now+40))
                    return enableRoutine(a)?RoutineMotion.MOVING:RoutineMotion.UNAVAILABLE;
                disableRoutine(a);
                return RoutineMotion.IDLE;
            }
            LANDING.remove(a.mob);
            if(a.mob.distanceToSqr(Vec3.atBottomCenterOf(target))<=2.25
                    && (wheel==null || CellarPassage.atStand(target,wheel,a.mob.blockPosition(),a.mob.getBoundingBox()))){
                if(needsGround && !a.mob.onGround())return RoutineMotion.MOVING;
                if(target.equals(a.navigation.getTargetPos())&&!a.navigation.isDone())a.navigation.stop();disableRoutine(a);return RoutineMotion.ARRIVED;
            }
            return target.equals(a.navigation.getTargetPos())&&!a.navigation.isDone()?(enableRoutine(a)?RoutineMotion.MOVING:RoutineMotion.UNAVAILABLE):RoutineMotion.IDLE;
        }catch(ReflectiveOperationException|LinkageError|RuntimeException e){return RoutineMotion.UNAVAILABLE;}
    }
    /** Genuine PathNavigation path; no teleport, chunk ticket or invented arrival. */
    public static RoutineMotion requestRoutine(VisitorIdentity id,ServerLevel level,BlockPos target,int maxDistance){
        return requestRoutine(id,level,target,maxDistance,null);
    }
    static RoutineMotion requestRoutine(VisitorIdentity id,ServerLevel level,BlockPos target,int maxDistance,@Nullable BlockPos bed){
        return requestRoutine(id,level,target,maxDistance,bed,false);
    }
    static RoutineMotion requestRoutine(VisitorIdentity id,ServerLevel level,BlockPos target,int maxDistance,
                                        @Nullable BlockPos bed,boolean cellarTrip){
        GroundAgent active=null;boolean keep=false;
        try {if(!hired(id,level))return RoutineMotion.MISSING;var a=groundAgent(id,level);if(a==null)return RoutineMotion.MISSING;active=a;
            if(!level.hasChunkAt(target)||a.mob.distanceToSqr(Vec3.atBottomCenterOf(target))>(double)maxDistance*maxDistance)return RoutineMotion.UNREACHABLE;
            var from=a.mob.blockPosition();int minX=Math.min(from.getX()>>4,target.getX()>>4),maxX=Math.max(from.getX()>>4,target.getX()>>4),minZ=Math.min(from.getZ()>>4,target.getZ()>>4),maxZ=Math.max(from.getZ()>>4,target.getZ()>>4);
            for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++)if(level.getChunkSource().getChunkNow(x,z)==null)return RoutineMotion.UNREACHABLE;
            if(!enableRoutine(a))return RoutineMotion.UNAVAILABLE;
            var path=bed==null?a.navigation.createPath(target,0,maxDistance)
                    :HomeResidence.pathTo(level,a.navigation,bed,target,maxDistance);
            if (bed==null && cellarTrip && (path==null || !path.canReach()))
                path=CellarPassage.retry(level,id,a.mob,a.navigation,target,maxDistance);
            if(path==null||!path.canReach()||!target.equals(path.getTarget()))return RoutineMotion.UNREACHABLE;
            if(a.navigation.moveTo(path,0.85)){keep=true;return RoutineMotion.MOVING;}return RoutineMotion.UNREACHABLE;
        }catch(ReflectiveOperationException|LinkageError|RuntimeException e){return RoutineMotion.UNAVAILABLE;}
        finally {if(active!=null&&!keep)try{disableRoutine(active);}catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){}}
    }
    public static void stopRoutine(VisitorIdentity id,ServerLevel level,BlockPos previous){
        try{var a=groundAgent(id,level);if(a!=null){if(previous.equals(a.navigation.getTargetPos())&&!a.navigation.isDone())a.navigation.stop();disableRoutine(a);}}catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){}
    }
    public static void lookAtRoutine(VisitorIdentity id,ServerLevel level,BlockPos point){
        try{var a=groundAgent(id,level);if(a!=null&&hired(id,level))a.mob.getLookControl().setLookAt(point.getX()+0.5,point.getY()+0.5,point.getZ()+0.5);}catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){}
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

    /** Only the newly imported, owned NPC with an empty preset may receive the fixed visit offer list. */
    public static boolean configureFreshTrader(Handle handle, VisitorIdentity id, ServerLevel level, MarketCatalog.VisitPlan plan,
            List<net.minecraft.world.item.trading.MerchantOffer> offers) {
        Api api = apiOrNull();
        if (api == null || !level.getServer().isSameThread() || !ensureTradeListener() || !handle.uuid().equals(id.npc())) return false;
        Object trade = null;
        Method setOffers = null;
        try {
            if (!ownedLive(api, id, level, handle.raw()) || offers.size() != plan.lots().size() || offers.isEmpty()) return false;
            trade = api.getTradingData.invoke(handle.raw());
            if (!(trade instanceof net.minecraft.world.item.trading.Merchant merchant)) return false;
            ClassLoader loader = EasyNpcBridge.class.getClassLoader();
            Class<?> tradingCap = Class.forName(TRADING_DATA,false,loader);
            setOffers=tradingCap.getMethod("setTradingOffers",net.minecraft.world.item.trading.MerchantOffers.class);
            if (!merchant.getOffers().isEmpty()) throw new IllegalStateException("fresh Frontier preset unexpectedly contains offers");
            Class<?> tradingSet = Class.forName(TRADING_DATA_SET,false,loader);
            Class<?> tradingType = Class.forName("de.markusbordihn.easynpc.data.trading.TradingType",false,loader);
            Class<?> actionType = Class.forName(ACTION_DATA_TYPE,false,loader);
            Class<?> dataSetClass = Class.forName(ACTION_DATA_SET,false,loader);
            Object set = tradingSet.getConstructor().newInstance();
            tradingSet.getMethod("setType",tradingType).invoke(set,Enum.valueOf(tradingType.asSubclass(Enum.class),"CUSTOM"));
            tradingSet.getMethod("setResetsEveryMin",int.class).invoke(set,0);
            var markerIds = new ArrayList<UUID>();
            for(int i=0;i<offers.size();i++) {
                var lot=plan.lots().get(i);
                UUID marker=SaleHistory.marker(id.npc(),lot.id());
                Object entry=api.actionDataClass.getConstructor(actionType,String.class).newInstance(api.customActionDataType,MarketTradeContract.MARKER_COMMAND);
                entry=api.actionDataClass.getMethod("withId",UUID.class).invoke(entry,marker);
                Object actions=dataSetClass.getConstructor().newInstance();
                dataSetClass.getMethod("add",api.actionDataClass).invoke(actions,entry);
                tradingSet.getMethod("setOfferAction",int.class,dataSetClass).invoke(set,i,actions);
                markerIds.add(marker);
            }
            var minecraftOffers=new net.minecraft.world.item.trading.MerchantOffers(); minecraftOffers.addAll(offers);
            tradingCap.getMethod("setTradingDataSet",tradingSet).invoke(trade,set);
            setOffers.invoke(trade,minecraftOffers);
            var actual=merchant.getOffers();
            var config=readConfig(api,handle.raw());
            if (actual.size()!=offers.size() || config==null || config.offerActions().size()!=offers.size()) throw new IllegalStateException("offer list mismatch");
            for(int i=0;i<offers.size();i++) {
                var wanted=offers.get(i); var got=actual.get(i);
                if(got.getUses()!=0 || got.getMaxUses()!=wanted.getMaxUses()
                        || !net.minecraft.world.item.ItemStack.matches(got.getBaseCostA(),wanted.getBaseCostA())
                        || !net.minecraft.world.item.ItemStack.matches(got.getCostB(),wanted.getCostB())
                        || !net.minecraft.world.item.ItemStack.matches(got.getResult(),wanted.getResult())
                        || !TradeAccounting.verifyConfig(config,MarketTradeContract.OFFER_SOURCE_PREFIX+i,markerIds.get(i)).accepted())
                    throw new IllegalStateException("offer verification failed slot "+i);
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            // Fail closed on a partial installation before returning to the game tick.
            if(trade!=null && setOffers!=null) try { setOffers.invoke(trade,new net.minecraft.world.item.trading.MerchantOffers()); }
                catch(ReflectiveOperationException | RuntimeException ignored) { }
            LOGGER.warn("Frontier fresh visitor catalog held: {}",error.toString());
            return false;
        }
    }

    /**
     * Идемпотентно регистрирует серверный листенер ON_TRADE и no-op исполнитель маркера
     * {@code frontier:market_trade}. Вызывается только после точной проверки версий; любая
     * ошибка отражения/связывания глушится и оставляет учёт выключенным без падения загрузки.
     */
    public static boolean ensureTradeListener() {
        if (!availability().available()) return false;
        Api api = apiOrNull();
        if (api == null) return false;
        synchronized (EasyNpcBridge.class) {
            try {
                if (markerExecutor == null) {
                    if (Boolean.TRUE.equals(api.isMarkerRegistered.invoke(null, api.markerId))) return false;
                    Object executor = Proxy.newProxyInstance(api.easyNpcClass.getClassLoader(),
                            new Class<?>[] {api.customActionExecutorClass},
                            (proxy, method, args) -> handleExecutorCall(proxy, method, args));
                    api.registerCustomAction.invoke(null, api.markerId, executor);
                    if (api.getCustomAction.invoke(null, api.markerId) != executor) return false;
                    markerExecutor = executor;
                }
                if (api.getCustomAction.invoke(null, api.markerId) != markerExecutor) return false;
                if (tradeListener == null) {
                    Object listener = Proxy.newProxyInstance(api.easyNpcClass.getClassLoader(),
                            new Class<?>[] {api.listenerClass},
                            (proxy, method, args) -> handleListenerCall(api, proxy, method, args));
                    api.registerListener.invoke(null, listener);
                    tradeListener = listener;
                }
                return true;
            } catch (Throwable error) {
                LOGGER.warn("Easy NPC trade listener registration held: {}", error.toString());
                return false;
            }
        }
    }

    private static @Nullable Object handleListenerCall(Api api, Object proxy, Method method,
            @Nullable Object[] args) {
        if (method.getDeclaringClass() == Object.class) return objectMethod(proxy, method, args);
        if (!"onActionExecuted".equals(method.getName()) || args == null || args.length != 3
                || args[0] == null || !api.easyNpcClass.isInstance(args[0])
                || args[1] == null || !api.actionDataClass.isInstance(args[1])
                || args[2] == null || !api.contextClass.isInstance(args[2])) {
            // Legacy-перегрузка без ActionContext не доказывает ON_TRADE и игнорируется.
            return null;
        }
        try {
            onActionExecuted(api, args[0], args[1], args[2]);
        } catch (Throwable error) {
            LOGGER.warn("Easy NPC trade callback ignored: {}", error.toString());
        }
        return null;
    }

    private static @Nullable Object handleExecutorCall(Object proxy, Method method, @Nullable Object[] args) {
        if (method.getDeclaringClass() == Object.class) return objectMethod(proxy, method, args);
        return null;
    }

    private static @Nullable Object objectMethod(Object proxy, Method method, @Nullable Object[] args) {
        return switch (method.getName()) {
            case "equals" -> args != null && args.length == 1 && proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            case "toString" -> "frontier:trade_listener@" + Integer.toHexString(System.identityHashCode(proxy));
            default -> null;
        };
    }

    private static void onActionExecuted(Api api, Object easyNpc, Object actionEntry, Object context)
            throws ReflectiveOperationException {
        if (markerExecutor == null || api.getCustomAction.invoke(null, api.markerId) != markerExecutor
                || api.contextEventType.invoke(context) != api.onTrade) return;
        if (api.actionDataType.invoke(actionEntry) != api.customActionDataType) return;
        Object command = api.actionCommand.invoke(actionEntry);
        if (!(command instanceof String text) || !MarketTradeContract.MARKER_COMMAND.equals(text)) return;
        Object conditionData = api.actionConditionDataSet.invoke(actionEntry);
        if (conditionData == null || !Boolean.TRUE.equals(api.conditionIsEmpty.invoke(conditionData))) return;
        if (!(api.actionId.invoke(actionEntry) instanceof UUID actionId)) return;

        Object sourceObject = api.contextSourceId.invoke(context);
        String sourceId;
        if (sourceObject == null) {
            sourceId = null;
        } else if (sourceObject instanceof ResourceLocation location) {
            sourceId = location.toString();
        } else {
            return;
        }
        if (!(api.contextInitiator.invoke(context) instanceof ServerPlayer player)) return;
        if (!(api.getEntity.invoke(easyNpc) instanceof Entity entity) || entity.isRemoved() || !entity.isAlive()) return;
        if (!(entity.level() instanceof ServerLevel level)) return;
        if (!(api.getEntityUuid.invoke(easyNpc) instanceof UUID npcUuid)) return;

        TradeAccounting.ConfigView config = readConfig(api, easyNpc);
        if (config == null) return;
        var decision = TradeAccounting.verifyConfig(config, sourceId, actionId);
        if (!decision.accepted() || decision.offerIndex() == null) return;
        if (!level.getServer().isSameThread() || player.isRemoved() || !player.isAlive()) return;
        Object trade = api.getTradingData.invoke(easyNpc);
        if (!(trade instanceof net.minecraft.world.item.trading.Merchant merchant)
                || merchant.getTradingPlayer() != player) return;
        Object set = api.getTradingDataSet.invoke(trade);
        if (set == null || !Integer.valueOf(0).equals(api.getResetsEveryMin.invoke(set))) return;
        var offers = merchant.getOffers();
        int slot = decision.offerIndex();
        if (offers == null || slot >= offers.size() || slot >= TradeAccounting.MAX_OFFERS) return;
        var offer = offers.get(slot);
        int uses = offer.getUses();
        if (uses <= 0 || uses > offer.getMaxUses()) return;

        CoreValidation validation = validateTrader(api, easyNpc, entity, level, player, npcUuid);
        if (validation.core() == null
                || TradeAccounting.validateTrader(validation.facts()) != TradeAccounting.RejectReason.OK) {
            return;
        }
        validation.core().recordCompletedDeal(npcUuid, slot, actionId, uses, offers);
    }

    private static @Nullable TradeAccounting.ConfigView readConfig(Api api, Object easyNpc)
            throws ReflectiveOperationException {
        Object eventData = api.getActionEventData.invoke(easyNpc);
        if (eventData == null) return null;
        Object eventSet = api.getActionEventSet.invoke(eventData);
        if (eventSet == null) return null;
        Object eventOnTrade = api.getActionEvents.invoke(eventSet, api.onTrade);
        List<TradeAccounting.ActionView> eventActions = readActions(api, eventOnTrade);
        if (eventActions == null) return null;

        Object tradingData = api.getTradingData.invoke(easyNpc);
        if (tradingData == null) return null;
        Object tradingSet = api.getTradingDataSet.invoke(tradingData);
        if (tradingSet == null) return null;
        Object offersObject = api.getOfferActions.invoke(tradingSet);
        if (!(offersObject instanceof Map<?, ?> offers)) return null;
        Map<Integer, List<TradeAccounting.ActionView>> offerActions = new HashMap<>();
        for (Map.Entry<?, ?> entry : offers.entrySet()) {
            if (!(entry.getKey() instanceof Integer index) || index < 0) return null;
            List<TradeAccounting.ActionView> actions = readActions(api, entry.getValue());
            if (actions == null) return null;
            offerActions.put(index, actions);
        }
        return new TradeAccounting.ConfigView(eventActions, offerActions);
    }

    private static @Nullable List<TradeAccounting.ActionView> readActions(Api api, @Nullable Object dataSet)
            throws ReflectiveOperationException {
        if (dataSet == null) return List.of();
        Object ordered = api.getOrderedEntries.invoke(dataSet);
        if (!(ordered instanceof List<?> entries)) return null;
        List<TradeAccounting.ActionView> views = new ArrayList<>();
        for (Object entry : entries) {
            if (entry == null) return null;
            Object id = api.actionId.invoke(entry);
            Object type = api.actionDataType.invoke(entry);
            Object command = api.actionCommand.invoke(entry);
            Object conditions = api.actionConditionDataSet.invoke(entry);
            boolean hasConditions = conditions == null
                    || !Boolean.TRUE.equals(api.conditionIsEmpty.invoke(conditions));
            views.add(new TradeAccounting.ActionView(id instanceof UUID uuid ? uuid : null,
                    type instanceof Enum<?> value ? value.name() : null,
                    command instanceof String text ? text : null, hasConditions));
        }
        return List.copyOf(views);
    }

    private record CoreValidation(TradeAccounting.TraderFacts facts, @Nullable FactoriaCoreBlockEntity core) {}

    private static CoreValidation validateTrader(Api api, Object easyNpc, Entity entity, ServerLevel level,
            ServerPlayer player, UUID npcUuid) throws ReflectiveOperationException {
        String levelDimension = level.dimension().location().toString();
        Object actualMarkerObject = api.customIdentifier.invoke(easyNpc);
        String actualMarker = actualMarkerObject instanceof ResourceLocation marker ? marker.toString() : null;

        MarketStallRegistry.StallClaim claim = MarketStallRegistry.get(level).claimForNpc(npcUuid);
        TradeAccounting.StallClaimFacts claimFacts = null;
        String expectedMarker = null;
        FactoriaCoreBlockEntity coreEntity = null;
        TradeAccounting.CoreFacts coreFacts = null;
        boolean stallBlockValid = false;

        if (claim != null) {
            claimFacts = new TradeAccounting.StallClaimFacts(claim.corePos().asLong(), claim.owner(), claim.npc(),
                    claim.stallPos().asLong(), claim.dimension());
            try {
                expectedMarker = new VisitorIdentity(claim.npc(), claim.owner(), claim.dimension(), claim.corePos())
                        .marker().toString();
            } catch (IllegalArgumentException ignored) {
                expectedMarker = null;
            }
            if (level.hasChunkAt(claim.stallPos())) {
                var stallState = level.getBlockState(claim.stallPos());
                stallBlockValid = stallState.is(Frontier.MARKET_STALL.get())
                        && stallState.getValue(MarketStallBlock.SYSTEM);
            }
            if (level.hasChunkAt(claim.corePos())
                    && level.getBlockEntity(claim.corePos()) instanceof FactoriaCoreBlockEntity core
                    && core.getLevel() == level) {
                coreEntity = core;
                MarketZone zone = core.marketZone();
                boolean zoneActive = zone != null;
                boolean zoneContainsStall = zone != null && StallSiteRules.inside(zone, claim.stallPos());
                List<TradeAccounting.ActiveVisitFacts> active = new ArrayList<>();
                for (FactoriaCoreBlockEntity.ActiveNpc npc : core.activeNpcs()) {
                    active.add(new TradeAccounting.ActiveVisitFacts(npc.uuid(), npc.role(), npc.since(), npc.leaveAt(),
                            npc.stallPos() == null ? TradeAccounting.ActiveVisitFacts.NO_STALL
                                    : npc.stallPos().asLong()));
                }
                coreFacts = new TradeAccounting.CoreFacts(core.owner(), levelDimension, core.getBlockPos().asLong(),
                        core.isFormed(), zoneActive, zoneContainsStall, active);
            }
        }
        TradeAccounting.RecoveryFacts recoveryFacts = null;
        VisitorRecoveryRegistry.Intent intent = VisitorRecoveryRegistry.get(level).get(npcUuid);
        if (intent != null) {
            VisitorIdentity id = intent.id();
            recoveryFacts = new TradeAccounting.RecoveryFacts(id.npc(), id.owner(), id.dimension(),
                    id.core().asLong(), intent.stall() == null ? TradeAccounting.ActiveVisitFacts.NO_STALL
                            : intent.stall().asLong(), intent.retiring());
        }
        String entityDimension = entity.level() instanceof ServerLevel serverLevel
                ? serverLevel.dimension().location().toString() : null;
        TradeAccounting.TraderFacts facts = new TradeAccounting.TraderFacts(
                player.getUUID(),
                player.level() == level,
                levelDimension,
                npcUuid,
                actualMarker,
                entityDimension,
                entity.level() == level && !entity.isRemoved() && entity.isAlive(),
                expectedMarker,
                claimFacts,
                coreFacts,
                recoveryFacts,
                stallBlockValid,
                level.getGameTime());
        return new CoreValidation(facts, coreEntity);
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

        Class<?> actionSet = Class.forName(ACTION_DATA_SET, false, loader);
        Class<?> eventSet = Class.forName(ACTION_EVENT_SET, false, loader);
        Class<?> actionEventCap = Class.forName(ACTION_EVENT_DATA, false, loader);
        Class<?> actionType = Class.forName(ACTION_DATA_TYPE, false, loader);
        Class<?> conditionSet = Class.forName(CONDITION_DATA_SET, false, loader);
        Class<?> tradingCap = Class.forName(TRADING_DATA, false, loader);
        Class<?> tradingSet = Class.forName(TRADING_DATA_SET, false, loader);
        Class<?> actionRegistry = Class.forName(ACTION_REGISTRY, false, loader);
        Class<?> executor = Class.forName(CUSTOM_ACTION_EXECUTOR, false, loader);
        Object onTrade = Enum.valueOf(eventType.asSubclass(Enum.class), "ON_TRADE");
        Object custom = Enum.valueOf(actionType.asSubclass(Enum.class), "CUSTOM");
        listener.getMethod("onActionExecuted", easyNpc, actionData, context);
        return new Api(easyNpc, find, spawn, despawnRaw, deleteUuid, getEntityUuid, getEntity, customIdentifier,
                metadata, isDeleted, isLoaded, metadataMarker, metadataDimension, navigation, setHome, despawned,
                listener, actionData, context, executor, onTrade, custom, ResourceLocation.parse(MarketTradeContract.MARKER_COMMAND),
                registry.getMethod("registerActionEventListener", listener),
                actionRegistry.getMethod("register", ResourceLocation.class, executor),
                actionRegistry.getMethod("isRegistered", ResourceLocation.class), actionRegistry.getMethod("get", ResourceLocation.class),
                context.getMethod("eventType"), context.getMethod("initiator"), context.getMethod("sourceId"),
                actionData.getMethod("id"), actionData.getMethod("actionDataType"), actionData.getMethod("command"),
                actionData.getMethod("conditionDataSet"), conditionSet.getMethod("isEmpty"),
                easyNpc.getMethod("getEasyNPCActionEventData"), actionEventCap.getMethod("getActionEventSet"),
                eventSet.getMethod("getActionEvents", eventType), easyNpc.getMethod("getEasyNPCTradingData"),
                tradingCap.getMethod("getTradingDataSet"), tradingSet.getMethod("getOfferActions"),
                actionSet.getMethod("getOrderedEntries"), tradingSet.getMethod("getResetsEveryMin"));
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
            Method metadata, Method isDeleted, Method isLoaded, Method metadataMarker, Method metadataDimension, Method navigation, Method setHome, Object despawned,
            Class<?> listenerClass, Class<?> actionDataClass, Class<?> contextClass, Class<?> customActionExecutorClass,
            Object onTrade, Object customActionDataType, ResourceLocation markerId,
            Method registerListener, Method registerCustomAction, Method isMarkerRegistered, Method getCustomAction,
            Method contextEventType, Method contextInitiator, Method contextSourceId,
            Method actionId, Method actionDataType, Method actionCommand, Method actionConditionDataSet, Method conditionIsEmpty,
            Method getActionEventData, Method getActionEventSet, Method getActionEvents, Method getTradingData,
            Method getTradingDataSet, Method getOfferActions, Method getOrderedEntries, Method getResetsEveryMin) {}
}
