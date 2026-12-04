package tfc.destroy.extras.client;

import blusunrize.immersiveengineering.api.IEProperties;
import blusunrize.immersiveengineering.api.multiblocks.blocks.registry.MultiblockBlockEntityMaster;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import tfc.destroy.extras.electrolyzer.ElectrolyzerLogic;
import tfc.destroy.extras.electrolyzer.ElectrolyzerStatus;

/** Светящиеся сегменты на существующем табло: работа видна даже с минимальными частицами и в темноте. */
public final class ElectrolyzerIndicatorRenderer implements BlockEntityRenderer<MultiblockBlockEntityMaster<ElectrolyzerLogic.State>> {
    public ElectrolyzerIndicatorRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(MultiblockBlockEntityMaster<ElectrolyzerLogic.State> master, float partialTicks,
                       PoseStack pose, MultiBufferSource buffer, int light, int overlay) {
        if (master.getLevel() == null || master.getHelper().getState().status() != ElectrolyzerStatus.RUNNING) return;
        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(180 - master.getBlockState().getValue(IEProperties.FACING_HORIZONTAL).toYRot()));
        pose.translate(-0.5, 0, -0.5);
        var vertices = buffer.getBuffer(RenderType.lightning());
        int bright = (int) (master.getLevel().getGameTime() / 4 % 5);
        for (int i = 0; i < 5; i++) {
            int green = i == bright ? 255 : 85;
            int red = i == bright ? 95 : 20;
            segment(vertices, pose, 0.15F + i * 0.145F, red, green);
        }
        pose.popPose();
    }

    private static void segment(VertexConsumer vertices, PoseStack pose, float x, int red, int green) {
        // OBJ: плоскость табло z=0.95, границы x=0.05..0.95, y=1..1.55 относительно мастер-блока.
        vertices.addVertex(pose.last().pose(), x, 1.13F, 0.952F).setColor(red, green, 65, 255);
        vertices.addVertex(pose.last().pose(), x + 0.105F, 1.13F, 0.952F).setColor(red, green, 65, 255);
        vertices.addVertex(pose.last().pose(), x + 0.105F, 1.39F, 0.952F).setColor(red, green, 65, 255);
        vertices.addVertex(pose.last().pose(), x, 1.39F, 0.952F).setColor(red, green, 65, 255);
    }

    @Override
    public boolean shouldRenderOffScreen(MultiblockBlockEntityMaster<ElectrolyzerLogic.State> master) {
        return true;
    }
}
