package tfc.destroy.extras.devtest.mixin;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tfc.destroy.extras.devtest.FeedbackProbe;

/** Измерение результата ParticleEngine находится только в jar стенда. */
@Mixin(ParticleEngine.class)
public class FeedbackParticlesMixin {
    @Inject(method = "createParticle", at = @At("RETURN"))
    private void feedbackCreated(ParticleOptions options, double x, double y, double z,
                                 double dx, double dy, double dz, CallbackInfoReturnable<Particle> ci) {
        if (ci.getReturnValue() != null) FeedbackProbe.particle(options);
    }
}
