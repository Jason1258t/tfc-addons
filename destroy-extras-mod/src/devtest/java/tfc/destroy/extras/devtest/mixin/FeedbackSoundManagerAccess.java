package tfc.destroy.extras.devtest.mixin;

import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Измеряет реальную громкость движка, включая изменения фоновых модов. */
@Mixin(SoundManager.class)
public interface FeedbackSoundManagerAccess {
    @Accessor("soundEngine")
    SoundEngine feedbackEngine();
}
