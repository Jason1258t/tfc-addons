package frontier;

import com.mojang.logging.LogUtils;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;

/** The face key lives in Easy NPC's saved skin path. Changing a job only replaces the final segment. */
final class ResidentClothes {
    private static final String BASE="frontier:textures/entity/humanoid/", ROOT=BASE+"wardrobe/";
    private static final String API="de.markusbordihn.easynpc.";
    private ResidentClothes() {}

    private static final class Faces {
        static final List<String> ALL=read();
        private static List<String> read() {
            try (var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                    ResidentClothes.class.getResourceAsStream("/frontier-faces.txt")),StandardCharsets.UTF_8))) {
                return in.lines().toList();
            } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        }
    }

    static String target(String current,String job,int seed) {
        String key;
        if ("applicant".equals(job)) {
            if (!current.equals(BASE+"guest_job_seeker.png")) return null;
            key=Faces.ALL.get(Math.floorMod(seed,Faces.ALL.size()));
        } else if (current.equals(BASE+"guest_traveler.png") && "farmer".equals(job)) {
            key="bo";
        } else if (current.equals(BASE+"guest_job_seeker.png")) {
            key="mira"; // pre-wardrobe Classic
        } else {
            if (!current.startsWith(ROOT)) return null;
            var parts=current.substring(ROOT.length()).split("/",-1);
            if (parts.length!=2 || !Faces.ALL.contains(parts[0]) || !parts[1].matches("[a-z_]+[.]png")) return null;
            key=parts[0];
        }
        if (!"applicant".equals(job) && !"farmer".equals(job) && !SettlementRoles.get().contains(job)) return null;
        return ROOT+key+"/"+job+".png";
    }

    // Only after ownership and the job transition have been confirmed. Cosmetics must never retry payroll.
    static void wear(Entity entity,String job) {
        if (entity==null || !BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString().equals("easy_npc:humanoid")) return;
        try {
            var skin=Class.forName(API+"entity.easynpc.data.SkinDataCapable");
            var entry=Class.forName(API+"data.skin.SkinDataEntry");
            var previous=skin.getMethod("getSkinDataEntry").invoke(entity);
            if (previous==null) return;
            var tag=(CompoundTag)entry.getMethod("createTag").invoke(previous);
            if (!"RESOURCE_LOCATION".equals(tag.getString("Type"))) return;
            String path=target(tag.getString("Texture"),job,entity.getUUID().hashCode());
            if (path==null || path.equals(tag.getString("Texture"))) return;
            tag.putString("Texture",path);
            tag.putBoolean("DisableLayers",false);
            var next=entry.getConstructor(CompoundTag.class).newInstance(tag);
            if (!ResourceLocation.parse(path).equals(entry.getMethod("texture").invoke(next)))
                throw new IllegalStateException("Easy NPC skin entry mismatch");
            skin.getMethod("setSkinDataEntry",entry).invoke(entity,next);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            LogUtils.getLogger().warn("Frontier outfit unavailable for {} ({})",entity.getUUID(),job,error);
        }
    }
}
