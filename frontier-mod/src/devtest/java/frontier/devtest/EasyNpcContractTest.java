package frontier.devtest;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import frontier.VisitorRules;

/**
 * Контрактная проверка кандидатов без запуска Minecraft и без установки модов:
 * SHA-256, метаданные neoforge.mods.toml и точные сигнатуры API через отдельный URLClassLoader.
 */
public final class EasyNpcContractTest {
    private static final String EASY_NPC_SHA = "b64cb27539108c4874274f4813bdb1622b873fff2e760aad34e6954d4625a4c1";
    private static final String NUMISMATICS_SHA = "d33a33b46f923462ae6806a024851afaefa473ced0e95bf405f8ebc13abce767";
    private static final String HANDLER = "de.markusbordihn.easynpc.api.handler.EasyNPCEntityHandler";
    private static final String EASY_NPC = "de.markusbordihn.easynpc.entity.easynpc.EasyNPC";
    private static final String REMOVAL = "de.markusbordihn.easynpc.data.npc.NPCRemovalReason";
    private static final String REGISTRY = "de.markusbordihn.easynpc.api.event.EasyNPCEventRegistry";
    private static final String LISTENER = "de.markusbordihn.easynpc.api.event.ActionEventListener";
    private static final String CONTEXT = "de.markusbordihn.easynpc.data.action.ActionContext";
    private static final String EVENT_TYPE = "de.markusbordihn.easynpc.data.action.ActionEventType";
    private static final String ACTION_DATA = "de.markusbordihn.easynpc.data.action.ActionDataEntry";

    public static void main(String[] args) throws Exception {
        Path easyNpcJar = Path.of(property("frontier.easyNpcJar", args, 0));
        Path numismaticsJar = Path.of(property("frontier.numismaticsJar", args, 1));
        check(Files.isRegularFile(easyNpcJar), "нет candidate jar Easy NPC: " + easyNpcJar);
        check(Files.isRegularFile(numismaticsJar), "нет candidate jar Numismatics: " + numismaticsJar);
        check(EASY_NPC_SHA.equals(sha256(easyNpcJar)), "SHA-256 Easy NPC не совпал с закреплённым");
        check(NUMISMATICS_SHA.equals(sha256(numismaticsJar)), "SHA-256 Numismatics не совпал с закреплённым");

        try (JarFile easy = new JarFile(easyNpcJar.toFile()); JarFile numismatics = new JarFile(numismaticsJar.toFile())) {
            Manifest manifest = easy.getManifest();
            check("7.20.0".equals(manifest.getMainAttributes().getValue("Implementation-Version")),
                    "Implementation-Version Easy NPC = 7.20.0");
            String easyToml = read(easy, "META-INF/neoforge.mods.toml");
            check(easyToml.contains("modId = \"easy_npc\""), "modId easy_npc");
            check(easyToml.contains("version = \"${file.jarVersion}\""), "версия Easy NPC из манифеста");
            check(easyToml.contains("modId = \"easy_model_entities\"") && easyToml.contains("[2.6.0,3.0.0)"),
                    "опциональная зависимость easy_model_entities");
            check(easyToml.contains("easy_npc.neoforge.mixins.json") && easyToml.contains("easy_npc.cobblemon.mixins.json"),
                    "миксины Easy NPC");
            String numToml = read(numismatics, "META-INF/neoforge.mods.toml");
            check(numToml.contains("modId = \"numismatics\""), "modId numismatics");
            check(numToml.contains("version = \"1.1.0+neoforge-mc1.21.1\""), "версия Numismatics");
            check(numToml.contains("modId = \"create\"") && numToml.contains("[6.0.10,6.1.0)"), "диапазон Create");
            check(numToml.contains("modId = \"neoforge\"") && numToml.contains("[21.1.228,)"), "диапазон NeoForge");
            check(numToml.contains("numismatics-common.mixins.json") && numToml.contains("numismatics.mixins.json"),
                    "миксины Numismatics");
            boolean hasBasePresets = easy.stream()
                    .anyMatch(entry -> entry.getName().startsWith("data/easy_npc/api/preset/base/"));
            check(hasBasePresets, "базовые пресеты Easy NPC присутствуют");
        }

        try (URLClassLoader loader = new URLClassLoader(
                new URL[] {easyNpcJar.toUri().toURL(), numismaticsJar.toUri().toURL()},
                EasyNpcContractTest.class.getClassLoader())) {
            Class<?> handler = load(loader, HANDLER);
            Class<?> easyNpc = load(loader, EASY_NPC);
            Class<?> removal = load(loader, REMOVAL);
            Class<?> registry = load(loader, REGISTRY);
            Class<?> listener = load(loader, LISTENER);
            Class<?> context = load(loader, CONTEXT);
            Class<?> eventType = load(loader, EVENT_TYPE);
            Class<?> actionData = load(loader, ACTION_DATA);
            Class<?> resourceLocation = load(loader, "net.minecraft.resources.ResourceLocation");
            Class<?> serverLevel = load(loader, "net.minecraft.server.level.ServerLevel");
            Class<?> serverPlayer = load(loader, "net.minecraft.server.level.ServerPlayer");
            Class<?> vec3 = load(loader, "net.minecraft.world.phys.Vec3");

            Method find = require(handler, "find", UUID.class, serverLevel);
            check(find.getReturnType() == Optional.class, "find возвращает Optional");
            Method spawn = require(handler, "spawnFromPreset", resourceLocation, serverLevel, vec3, UUID.class, serverPlayer, resourceLocation);
            check(spawn.getReturnType() == Optional.class, "spawnFromPreset возвращает Optional");
            check(require(handler, "despawn", easyNpc, removal).getReturnType() == boolean.class,
                    "despawn(EasyNPC, NPCRemovalReason) -> boolean");
            check(require(handler, "despawn", UUID.class, serverLevel, removal).getReturnType() == boolean.class,
                    "despawn(UUID, ServerLevel, NPCRemovalReason) -> boolean");
            check(require(handler, "delete", UUID.class, serverLevel).getReturnType() == boolean.class,
                    "delete(UUID, ServerLevel) -> boolean");
            check(require(easyNpc, "getEntityUUID").getReturnType() == UUID.class, "EasyNPC.getEntityUUID() -> UUID");
            check(require(easyNpc, "getCustomNPCIdentifier").getReturnType() == resourceLocation, "custom identifier");
            require(easyNpc, "getEntity");
            var manager = load(loader, "de.markusbordihn.easynpc.entity.NPCEntityManager");
            var metadata = load(loader, "de.markusbordihn.easynpc.data.npc.NPCEntityMetadata");
            check(require(manager, "getMetadata", UUID.class).getReturnType() == Optional.class, "saved NPC metadata");
            check(require(manager, "isNPCDeleted", UUID.class).getReturnType() == boolean.class, "delete tombstone");
            check(require(handler, "isLoaded", UUID.class).getReturnType() == boolean.class, "global loaded");
            check(require(metadata, "customIdentifier").getReturnType() == resourceLocation, "saved custom marker");
            check(require(metadata, "dimension").getReturnType() == String.class, "saved dimension");
            var navigation = load(loader, "de.markusbordihn.easynpc.entity.easynpc.data.NavigationDataCapable");
            require(easyNpc, "getEasyNPCNavigationData");
            require(navigation, "setHomePosition", load(loader, "net.minecraft.core.BlockPos"));
            var presetType = load(loader, "de.markusbordihn.easynpc.data.preset.PresetType");
            var security = load(loader, "de.markusbordihn.easynpc.security.PresetSecurity");
            var validator = require(security, "validateResourceLocation", presetType, resourceLocation);
            Object dataType = enumConstant(presetType, "DATA");
            var allowedMethod = load(loader, "de.markusbordihn.easynpc.security.SecurityDecision").getMethod("allowed");
            var objectiveType = load(loader, "de.markusbordihn.easynpc.data.objective.ObjectiveType");
            check(Boolean.FALSE.equals(allowedMethod.invoke(validator.invoke(null, dataType,
                    ResourceLocation.parse("frontier:trader_supplier")))), "старый bare id отклоняется фактическим API");
            for (String role : java.util.List.of(VisitorRules.ROLE_TRADER_SUPPLIER, VisitorRules.ROLE_TRADER_BROKER, VisitorRules.ROLE_GUEST)) {
                ResourceLocation location = ResourceLocation.parse(VisitorRules.presetId(role));
                check(Boolean.TRUE.equals(allowedMethod.invoke(validator.invoke(null, dataType, location))), "API допускает " + location);
                String path = "/data/" + location.getNamespace() + "/" + location.getPath();
                try (var stream = EasyNpcContractTest.class.getResourceAsStream(path)) {
                    check(stream != null, "ресурс существует " + path);
                    var root = TagParser.parseTag(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                    var data = root.getCompound("data");
                    check(root.contains("PresetMetadata", Tag.TAG_COMPOUND)
                            && "easy_npc:humanoid".equals(data.getString("id"))
                            && data.getInt("EasyNPCVersion") == 3, "minimal wrapper " + role);
                    check(!data.contains("TradingData") && !data.contains("ActionData"), "нет чужих лотов/команд " + role);
                    var objectives = data.getCompound("ObjectiveData").getList("ObjectiveDataSet", Tag.TAG_COMPOUND);
                    boolean home = false;
                    for (int i = 0; i < objectives.size(); i++) {
                        String type = objectives.getCompound(i).getString("Type");
                        enumConstant(objectiveType, type);
                        if ("RANDOM_STROLL_AROUND_HOME".equals(type)) home = true;
                    }
                    check(home == VisitorRules.isGuest(role), "роль прогулки по дому");
                }
            }

            for (String role : java.util.List.of(VisitorRules.ROLE_TRADER_SUPPLIER, VisitorRules.ROLE_TRADER_BROKER,
                    VisitorRules.ROLE_GUEST, "guest_job_seeker")) {
                checkSkin(loader, role);
            }
            checkWardrobe(loader);
            Object despawned = enumConstant(removal, "DESPAWNED");
            Object restorable = removal.getMethod("isRestorableReason").invoke(despawned);
            check(Boolean.TRUE.equals(restorable), "DESPAWNED восстанавливаем причиной, поэтому нужен delete");

            require(registry, "registerActionEventListener", listener);
            require(registry, "unregisterActionEventListener", listener);
            require(listener, "onActionExecuted", easyNpc, serverPlayer, actionData);
            require(listener, "onActionExecuted", easyNpc, actionData, context);
            check(require(context, "eventType").getReturnType() == eventType, "ActionContext.eventType()");
            check(require(context, "initiator").getReturnType() == serverPlayer, "ActionContext.initiator()");
            check(require(context, "audience").getReturnType() == java.util.List.class, "ActionContext.audience()");
            check(require(context, "sourceId").getReturnType() == resourceLocation, "ActionContext.sourceId()");
            Object onTrade = enumConstant(eventType, "ON_TRADE");
            check("ON_TRADE".equals(onTrade.toString()), "ActionEventType.ON_TRADE");
            check(require(actionData, "id").getReturnType() == UUID.class, "ActionDataEntry.id()");
            check(require(actionData, "actionDataType").getReturnType().getSimpleName().equals("ActionDataType"),
                    "ActionDataEntry.actionDataType()");
            check(require(actionData, "command").getReturnType() == String.class, "ActionDataEntry.command()");
        }
        System.out.println("FRONTIER EASY NPC CONTRACT PASS");
    }

    /** Exercise the pinned mod's NBT decoder and persistence without creating a world or loading a renderer. */
    private static void checkSkin(ClassLoader loader, String role) throws Exception {
        String preset = "/data/frontier/easy_npc/preset/" + role + ".npc.snbt";
        String texture = "textures/entity/humanoid/" + role + ".png";
        ResourceLocation expected = ResourceLocation.fromNamespaceAndPath("frontier", texture);
        try (InputStream input = EasyNpcContractTest.class.getResourceAsStream(preset);
                InputStream image = EasyNpcContractTest.class.getResourceAsStream("/assets/frontier/" + texture)) {
            check(input != null && image != null, "нет пресета или PNG для " + role);
            var png = javax.imageio.ImageIO.read(image);
            check(png != null && png.getWidth() == 64 && png.getHeight() == 64 && png.getColorModel().hasAlpha(),
                    "нужна развёртка 64x64 с альфа-каналом: " + role);
            var root = TagParser.parseTag(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            var data = root.getCompound("data");
            var metadata = root.getCompound("PresetMetadata");
            check("easy_npc:humanoid".equals(metadata.getString("entityTypeId"))
                    && "easy_npc:humanoid".equals(data.getString("id")), "модель человека " + role);
            check("STEVE".equals(metadata.getString("variantType")) && "STEVE".equals(data.getString("VariantType"))
                    && !data.contains("VillagerData"), "Classic без полей жителя " + role);
            var skin = data.getCompound("SkinData");
            check(skin.contains("DisableLayers", Tag.TAG_BYTE) && !skin.getBoolean("DisableLayers"),
                    "нужен второй слой скина " + role);
            var type = load(loader, "de.markusbordihn.easynpc.data.skin.SkinDataEntry");
            var decode = type.getConstructor(CompoundTag.class);
            Object entry = decode.newInstance(skin);
            for (int pass = 0; pass < 2; pass++) {
                check("RESOURCE_LOCATION".equals(((Enum<?>) require(type, "type").invoke(entry)).name()),
                        "не локальный ресурс " + role);
                check(expected.equals(require(type, "texture").invoke(entry)), "неверный путь скина " + role);
                check(Boolean.FALSE.equals(require(type, "disableLayers").invoke(entry)), "внешний слой игрока отключён " + role);
                check("".equals(require(type, "url").invoke(entry)), "неожиданный URL " + role);
                if (pass == 0) entry = decode.newInstance(require(type, "createTag").invoke(entry));
            }
            System.out.println("FRONTIER SKIN ROUNDTRIP PASS " + expected);
        }
    }

    private static void checkWardrobe(ClassLoader loader) throws Exception {
        var type=load(loader,"de.markusbordihn.easynpc.data.skin.SkinDataEntry");
        var api=load(loader,"de.markusbordihn.easynpc.entity.easynpc.data.SkinDataCapable");
        check(require(api,"getSkinDataEntry").getReturnType()==type,"skin getter");
        require(api,"setSkinDataEntry",type);
        var target=Class.forName("frontier.ResidentClothes").getDeclaredMethod("target",String.class,String.class,int.class);
        target.setAccessible(true);
        var ctor=type.getConstructor(CompoundTag.class);
        var base="frontier:textures/entity/humanoid/";
        var applicant=base+"guest_job_seeker.png";
        var faces=new java.util.HashSet<String>();
        for (int seed=-9;seed<=9;seed++) {
            var original=(String)target.invoke(null,applicant,"applicant",seed);
            check(faces.add(original),"distinct face");
            String prefix=original.substring(0,original.lastIndexOf('/')+1);
            String current=original;
            for (String job:java.util.List.of("warehouse_keeper","courier","warehouse_keeper")) {
                var next=(String)target.invoke(null,current,job,seed+1);
                check(next.equals(prefix+job+".png"),"face changed after transfer");
                var n=new CompoundTag();
                n.putString("Type","RESOURCE_LOCATION");
                n.putString("Texture",next);
                n.putBoolean("DisableLayers",false);
                var decoded=ctor.newInstance(require(type,"createTag").invoke(ctor.newInstance(n)));
                current=require(type,"texture").invoke(decoded).toString();
                check(next.equals(current),"lost face after save");
            }
            for (var job:frontier.SettlementRoles.get().labels().keySet())
                check(loader.getResource("assets/frontier/"+ResourceLocation.parse(
                        (String)target.invoke(null,original,job,seed)).getPath())!=null,"missing "+job);
        }
        check(target.invoke(null,base+"trader_supplier.png","cook",0)==null
                && target.invoke(null,"frontier:textures/entity/guest_job_seeker.png","cook",0)==null
                && target.invoke(null,applicant,"other",0)==null,"unrelated skin");
        System.out.println("FRONTIER WARDROBE PASS faces="+faces.size()+" transitions=57");
    }

    private static Class<?> load(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    private static Method require(Class<?> owner, String name, Class<?>... parameterTypes) throws NoSuchMethodException {
        return owner.getMethod(name, parameterTypes);
    }

    private static Object enumConstant(Class<?> enumType, String name) throws IllegalAccessException {
        for (Object constant : enumType.getEnumConstants()) {
            if (name.equals(((Enum<?>) constant).name())) return constant;
        }
        throw new IllegalStateException("нет enum-константы " + name);
    }

    private static String property(String key, String[] args, int index) {
        String value = System.getProperty(key);
        if (value != null && !value.isEmpty()) return value;
        if (args.length > index && !args[index].isEmpty()) return args[index];
        throw new IllegalStateException("не задан путь: -D" + key + "=<jar>");
    }

    private static String read(JarFile jar, String entry) throws Exception {
        var jarEntry = jar.getJarEntry(entry);
        if (jarEntry == null) throw new IllegalStateException("нет " + entry + " в " + jar.getName());
        try (InputStream input = jar.getInputStream(jarEntry)) {
            return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
