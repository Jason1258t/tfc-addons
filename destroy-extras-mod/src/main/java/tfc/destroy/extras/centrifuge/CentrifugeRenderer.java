package tfc.destroy.extras.centrifuge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import tfc.destroy.extras.DestroyExtras;

/** Чаша вращается только во время разделения с подтверждённым питанием EE. */
@EventBusSubscriber(modid = DestroyExtras.MOD_ID, value = Dist.CLIENT)
public final class CentrifugeRenderer implements BlockEntityRenderer<CentrifugeBlockEntity> {
    private static final ModelResourceLocation ROTOR =
        ModelResourceLocation.standalone(DestroyExtras.rl("block/centrifuge/inner"));

    @SubscribeEvent
    static void models(ModelEvent.RegisterAdditional event) {
        event.register(ROTOR);
    }

    @SubscribeEvent
    static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(Centrifuge.ENTITY.get(), context -> new CentrifugeRenderer());
    }

    @Override public void render(CentrifugeBlockEntity be, float partialTicks, PoseStack pose,
                                 MultiBufferSource buffer, int light, int overlay) {
        var client = Minecraft.getInstance();
        pose.pushPose();
        pose.translate(.5, 0, .5);
        pose.mulPose(Axis.YP.rotationDegrees(be.angle(partialTicks)));
        pose.translate(-.5, 0, -.5);
        client.getBlockRenderer().getModelRenderer().renderModel(pose.last(), buffer.getBuffer(RenderType.solid()),
            be.getBlockState(), client.getModelManager().getModel(ROTOR), 1, 1, 1, light, overlay);
        pose.popPose();
    }
}
