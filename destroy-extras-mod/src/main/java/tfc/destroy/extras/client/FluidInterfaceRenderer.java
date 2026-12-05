package tfc.destroy.extras.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.createmod.catnip.platform.NeoForgeCatnipServices;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.neoforged.neoforge.fluids.FluidStack;
import tfc.destroy.extras.fluids.FluidInterfaceBlock;
import tfc.destroy.extras.fluids.FluidInterfaceBlockEntity;

/** Два независимых уровня внутри стеклянных колб; пустой бак не рисует жидкость. */
public final class FluidInterfaceRenderer implements BlockEntityRenderer<FluidInterfaceBlockEntity> {
    public FluidInterfaceRenderer(BlockEntityRendererProvider.Context context) {}
    @Override public void render(FluidInterfaceBlockEntity entity, float partialTicks, PoseStack pose,
        MultiBufferSource buffer, int light, int overlay) {
        pose.pushPose();
        pose.translate(.5, 0, .5);
        pose.mulPose(Axis.YP.rotationDegrees(180 - entity.getBlockState().getValue(FluidInterfaceBlock.FACING).toYRot()));
        pose.translate(-.5, 0, -.5);
        draw(entity.input(), 3, pose, buffer, light);
        draw(entity.output(), 11, pose, buffer, light);
        pose.popPose();
    }
    private static void draw(FluidStack fluid, float x, PoseStack pose, MultiBufferSource buffer, int light) {
        if (fluid.isEmpty()) return;
        float height = 12 + 3f * fluid.getAmount() / FluidInterfaceBlockEntity.CAPACITY;
        NeoForgeCatnipServices.FLUID_RENDERER.renderFluidBox(fluid, x/16, 12f/16, 8f/16, (x+2)/16,
            height/16, 10f/16, buffer, pose, light, false, false);
    }
}
