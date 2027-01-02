package frontier.client;

import com.mojang.blaze3d.vertex.PoseStack;
import frontier.FactoriaCoreBlockEntity;
import frontier.Frontier;
import frontier.MarketOutline;
import frontier.MarketZone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** Постоянная клиентская рамка принятой сервером зоны; без частиц и зависимостей от оптимизаторов частиц. */
public final class MarketOutlineRenderer implements BlockEntityRenderer<FactoriaCoreBlockEntity> {
    public MarketOutlineRenderer(BlockEntityRendererProvider.Context context) {}

    @Override public boolean shouldRenderOffScreen(FactoriaCoreBlockEntity core) {
        // Ядро может быть вне кадра, когда сама площадь в кадре. Дистанция BER по-прежнему ограничена 64 блоками.
        return true;
    }

    @Override public AABB getRenderBoundingBox(FactoriaCoreBlockEntity core) {
        AABB ownBlock = new AABB(core.getBlockPos());
        MarketZone zone = core.marketZone();
        return zone == null ? ownBlock : ownBlock.minmax(MarketOutline.bounds(zone));
    }

    @Override public void render(FactoriaCoreBlockEntity core, float delta, PoseStack pose,
                                 MultiBufferSource buffer, int light, int overlay) {
        var player = Minecraft.getInstance().player;
        if (player == null || core.getLevel() != player.level()) return;
        MarketZone zone = core.marketZone();
        boolean holdingPlanner = player.getMainHandItem().is(Frontier.MARKET_PLANNER.get())
                || player.getOffhandItem().is(Frontier.MARKET_PLANNER.get());
        if (!MarketOutline.visible(core.isFormed(), zone != null, core.canManage(player), holdingPlanner)) return;
        BlockPos pos = core.getBlockPos();
        var vertices = buffer.getBuffer(RenderType.lines());
        for (AABB box : MarketOutline.boxes(zone)) {
            LevelRenderer.renderLineBox(pose, vertices, box.move(-pos.getX(), -pos.getY(), -pos.getZ()),
                    .05f, 1f, .8f, 1f);
        }
    }
}
