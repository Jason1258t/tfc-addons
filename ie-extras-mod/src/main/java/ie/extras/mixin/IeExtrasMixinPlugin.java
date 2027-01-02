package ie.extras.mixin;

import java.io.IOException;
import java.nio.file.Files;
import ie.extras.basin.ClfCompatibilityFingerprint;
import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Совместимость с необязательными модами */
public class IeExtrasMixinPlugin implements IMixinConfigPlugin {
    public static boolean basinHeat() {
        LoadingModList mods = LoadingModList.get();
        return mods != null && mods.getModFileById("create") != null && mods.getModFileById("woodencog") != null;
    }

    /** New compatibility hooks are gated by reviewed raw class bytes, including same-version forks. */
    private Boolean liquidHeatDecision;

    private static boolean exactMod(LoadingModList mods, ClfCompatibilityFingerprint.Required required) {
        if (mods == null) return false;
        var file = mods.getModFileById(required.id);
        if (file == null) return false;
        var info = file.getMods().stream().filter(mod -> required.id.equals(mod.getModId())).findFirst();
        if (info.isEmpty() || !required.version.equals(info.get().getVersion().toString())) return false;
        try {
            return required.matches(info.get().getVersion().toString(), Files.readAllBytes(file.getFile().findResource(required.resource)));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private boolean liquidBurnerHeat() {
        if (liquidHeatDecision != null) return liquidHeatDecision;
        LoadingModList mods = LoadingModList.get();
        liquidHeatDecision = exactMod(mods, ClfCompatibilityFingerprint.Required.CREATE)
                && exactMod(mods, ClfCompatibilityFingerprint.Required.WOODENCOG)
                && exactMod(mods, ClfCompatibilityFingerprint.Required.WOODENCOG_UTIL)
                && exactMod(mods, ClfCompatibilityFingerprint.Required.CLF);
        return liquidHeatDecision;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".ClfConsumptionMixin") || mixinClassName.endsWith(".ClfBurnerTemperatureMixin"))
            return liquidBurnerHeat();
        if (mixinClassName.endsWith(".EarmuffsRecipeMixin")) {
            LoadingModList mods = LoadingModList.get();
            return mods != null && mods.getModFileById("create") != null;
        }
        return !mixinClassName.endsWith(".BasinBlockEntityMixin") || basinHeat();
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
