package tfc.destroy.extras.client;

import blusunrize.immersiveengineering.api.IEProperties;
import blusunrize.immersiveengineering.api.multiblocks.blocks.registry.MultiblockBlockEntityMaster;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import tfc.destroy.extras.reactor.ReactorLogic;

/** Обе стойки принадлежат мастеру. Модель инструмента и установленной кассеты одна и та же. */
public final class ReactorModuleRenderer implements BlockEntityRenderer<MultiblockBlockEntityMaster<ReactorLogic.State>> {
    private final ItemRenderer renderer;

    public ReactorModuleRenderer(BlockEntityRendererProvider.Context context) {
        renderer = context.getItemRenderer();
    }

    @Override public void render(MultiblockBlockEntityMaster<ReactorLogic.State> master, float partialTicks,
                                 PoseStack pose, MultiBufferSource buffer, int light, int overlay) {
        if (master.getLevel() == null) return;
        var state = master.getHelper().getState();
        if (state.thermalDisplay().isEmpty() && state.pressureDisplay().isEmpty()) return;
        pose.pushPose();
        pose.translate(.5, 0, .5);
        pose.mulPose(Axis.YP.rotationDegrees(180 - master.getBlockState().getValue(IEProperties.FACING_HORIZONTAL).toYRot()));
        draw(state.thermalDisplay(), -18, master, pose, buffer, light, overlay);
        draw(state.pressureDisplay(), 18, master, pose, buffer, light, overlay);
        pose.popPose();
    }

    private void draw(ItemStack stack, int offset, MultiblockBlockEntityMaster<ReactorLogic.State> master,
                      PoseStack pose, MultiBufferSource buffer, int light, int overlay) {
        if (stack.isEmpty()) return;
        pose.pushPose();
        // Центр модели Y=8, подошва Y=2. Площадка на высоте 20/16, центр по Z совпадает с мастером.
        pose.translate(offset / 16d, 26 / 16d, 0);
        renderer.renderStatic(stack, ItemDisplayContext.NONE, light, overlay, pose, buffer, master.getLevel(), 0);
        pose.popPose();
    }

    @Override public boolean shouldRenderOffScreen(MultiblockBlockEntityMaster<ReactorLogic.State> master) {
        return true;
    }
}
