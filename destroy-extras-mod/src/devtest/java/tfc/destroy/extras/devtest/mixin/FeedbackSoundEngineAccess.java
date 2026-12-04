package tfc.destroy.extras.devtest.mixin;

import com.mojang.blaze3d.audio.Listener;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SoundEngine.class)
public interface FeedbackSoundEngineAccess {
    @Accessor("listener")
    Listener feedbackListener();
}
