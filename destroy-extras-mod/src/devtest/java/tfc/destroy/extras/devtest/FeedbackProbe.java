package tfc.destroy.extras.devtest;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundSourceEvent;
import net.neoforged.neoforge.client.event.sound.PlayStreamingSourceEvent;
import tfc.destroy.extras.devtest.mixin.FeedbackSoundEngineAccess;
import tfc.destroy.extras.devtest.mixin.FeedbackSoundManagerAccess;
import blusunrize.immersiveengineering.common.util.sound.MultiblockSound;
import net.minecraft.world.phys.Vec3;

/** Только devtest: учитывает действительно созданные частицы и звук, а не одно состояние машины. */
public final class FeedbackProbe {
    public static volatile boolean enabled;
    public static int bubbles;
    public static int sparks;
    public static int segments;
    private static int unmeasuredSounds;
    public static final List<SoundInstance> sounds = new ArrayList<>();
    public static final Set<SoundInstance> sources = ConcurrentHashMap.newKeySet();
    private static final List<PlaySoundEvent> soundEvents = new ArrayList<>();

    public static void reset() {
        System.out.println("ELECTROLYZERFEEDBACKCLIENT NOTE до сброса: звуки=" + sounds.size()
            + ", до включения измерителя=" + unmeasuredSounds);
        enabled = false;
        bubbles = sparks = segments = 0;
        sounds.clear();
        soundEvents.clear();
        sources.clear();
        enabled = true;
    }

    public static void source(PlaySoundSourceEvent event) {
        sourceStarted(event.getSound());
    }

    public static void streamingSource(PlayStreamingSourceEvent event) {
        sourceStarted(event.getSound());
    }

    private static void sourceStarted(SoundInstance sound) {
        if (enabled && sound.getLocation().equals(SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT.getLocation())) sources.add(sound);
    }

    private static SoundInstance sampleSound() {
        var sound = new MultiblockSound(() -> false, () -> false, Vec3.ZERO,
            SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT, true, 0.22F);
        sound.resolve(Minecraft.getInstance().getSoundManager());
        return sound;
    }

    public static boolean audioAssetReady() {
        var selected = sampleSound();
        var resource = Minecraft.getInstance().getResourceManager().getResource(selected.getSound().getPath());
        if (resource.isEmpty()) return false;
        try (var stream = resource.get().open()) {
            return java.util.Arrays.equals(stream.readNBytes(4), new byte[] {'O', 'g', 'g', 'S'});
        } catch (java.io.IOException error) {
            return false;
        }
    }

    public static void particle(ParticleOptions options) {
        if (!enabled) return;
        if (options.getType() == ParticleTypes.BUBBLE_POP) bubbles++;
        if (options.getType() == ParticleTypes.ELECTRIC_SPARK) sparks++;
    }

    public static void sound(PlaySoundEvent event) {
        var sound = event.getSound();
        if (sound != null && sound.getLocation().equals(SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT.getLocation())) {
            if (enabled) {
                sounds.add(sound);
                soundEvents.add(event);
            }
            else unmeasuredSounds++;
        }
    }

    public static String audioDescription() {
        var mc = Minecraft.getInstance();
        var manager = mc.getSoundManager();
        float gain = ((FeedbackSoundEngineAccess) ((FeedbackSoundManagerAccess) manager).feedbackEngine()).feedbackListener().getGain();
        var transforms = new LinkedHashSet<String>();
        int originalActive = 0;
        int actualActive = 0;
        int stopped = 0;
        for (int i = 0; i < sounds.size(); i++) {
            SoundInstance original = sounds.get(i);
            SoundInstance actual = soundEvents.get(i).getSound();
            transforms.add(original.getClass().getName() + " → " + (actual == null ? "null" : actual.getClass().getName())
                + (original == actual ? " (тот же)" : " (подмена)"));
            if (manager.isActive(original)) originalActive++;
            if (actual != null && manager.isActive(actual)) actualActive++;
            if (original instanceof TickableSoundInstance ticking && ticking.isStopped()) stopped++;
        }
        SoundInstance selected = sounds.isEmpty() ? sampleSound() : sounds.getFirst();
        if (sounds.isEmpty() || selected.getSound() == null) selected.resolve(manager);
        String asset = "не удалось выбрать ресурс";
        if (selected.getSound() != null) {
            var path = selected.getSound().getPath();
            var resource = mc.getResourceManager().getResource(path);
            if (resource.isEmpty()) asset = path + " ОТСУТСТВУЕТ";
            else try (var stream = resource.get().open()) {
                asset = path + " первые4байта=" + new String(stream.readNBytes(4), java.nio.charset.StandardCharsets.US_ASCII);
            } catch (java.io.IOException error) {
                asset = path + " ошибка=" + error;
            }
        }
        return "каналы=" + manager.getDebugString()
            + ", canPlay=" + selected.canPlaySound() + ", canStartSilent=" + selected.canStartSilent()
            + ", volume=" + selected.getVolume() + ", pitch=" + selected.getPitch()
            + ", category=" + selected.getSource() + ", categoryVolume=" + mc.options.getSoundSourceVolume(selected.getSource())
            + ", listenerGain=" + gain + ", activeOriginal=" + originalActive + ", activeActual=" + actualActive
            + ", stopped=" + stopped + ", реальные источники=" + sources.size()
            + ", instances=" + transforms + ", asset=" + asset + ", " + dynamicProfile();
    }

    /** Только текущий стендовый процесс: эквивалент активного окна без сохранения настроек Dynamic FPS. */
    public static void activeAudioProfile() {
        try {
            Class<?> dynamic = Class.forName("dynamic_fps.impl.DynamicFPSMod");
            if (!(Boolean) dynamic.getMethod("isDisabled").invoke(null)) dynamic.getMethod("toggleDisabled").invoke(null);
        } catch (ClassNotFoundException absent) {
            // В облегчённом клиенте мод может отсутствовать.
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Не удалось включить активный звуковой профиль стенда", error);
        }
    }

    public static boolean audioReady() {
        var manager = Minecraft.getInstance().getSoundManager();
        float gain = ((FeedbackSoundEngineAccess) ((FeedbackSoundManagerAccess) manager).feedbackEngine()).feedbackListener().getGain();
        return gain > 0.99F && dynamicMultiplier(SoundSource.MASTER) > 0.99F && dynamicMultiplier(SoundSource.BLOCKS) > 0.99F;
    }

    /** Изоляция только временного клиента стенда: чужие звуки с отсутствующими OGG не занимают каналы проверки. */
    public static void isolateAudio() {
        var mc = Minecraft.getInstance();
        for (SoundSource source : SoundSource.values()) {
            if (source != SoundSource.MASTER && source != SoundSource.BLOCKS)
                mc.options.getSoundSourceOptionInstance(source).set(0.0);
        }
        mc.getSoundManager().stop();
    }

    public static boolean coldAudioPool(String snapshot) {
        return snapshot.matches("Sounds: 0/\\d+ \\+ 0/\\d+");
    }

    public static boolean ownSoundsStopped() {
        var manager = Minecraft.getInstance().getSoundManager();
        return !sounds.isEmpty() && sounds.stream().allMatch(sound -> sound instanceof TickableSoundInstance ticking
            && ticking.isStopped() && !manager.isActive(sound));
    }

    private static float dynamicMultiplier(SoundSource source) {
        try {
            Class<?> smooth = Class.forName("dynamic_fps.impl.feature.volume.SmoothVolumeHandler");
            return (Float) smooth.getMethod("volumeMultiplier", SoundSource.class).invoke(null, source);
        } catch (ClassNotFoundException absent) {
            return 1;
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Не удалось измерить фоновую громкость стенда", error);
        }
    }

    private static String dynamicProfile() {
        try {
            Class<?> dynamic = Class.forName("dynamic_fps.impl.DynamicFPSMod");
            Object window = dynamic.getMethod("getWindow").invoke(null);
            return "DynamicFPS state=" + dynamic.getMethod("powerState").invoke(null)
                + ", disabled=" + dynamic.getMethod("isDisabled").invoke(null)
                + ", focused=" + (window == null ? "нет окна" : window.getClass().getMethod("isFocused").invoke(window))
                + ", multiplierMaster=" + dynamicMultiplier(SoundSource.MASTER)
                + ", multiplierBlocks=" + dynamicMultiplier(SoundSource.BLOCKS);
        } catch (ClassNotFoundException absent) {
            return "DynamicFPS отсутствует";
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Не удалось прочитать звуковой профиль стенда", error);
        }
    }
}
