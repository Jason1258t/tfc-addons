package tfc.destroy.extras.devtest.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tfc.destroy.extras.client.ElectrolyzerIndicatorRenderer;
import tfc.destroy.extras.devtest.FeedbackProbe;

/** Стенд учитывает отправленные на отрисовку сегменты табло. */
@Mixin(value = ElectrolyzerIndicatorRenderer.class, remap = false)
public class FeedbackIndicatorMixin {
    @Inject(method = "segment", at = @At("HEAD"))
    private static void segmentDrawn(VertexConsumer vertices, PoseStack pose, float x, int red, int green, CallbackInfo ci) {
        if (FeedbackProbe.enabled) FeedbackProbe.segments++;
    }
}
