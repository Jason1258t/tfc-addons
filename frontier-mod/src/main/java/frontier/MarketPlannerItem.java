package frontier;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/** Планировщик рынка: привязка к своему сформированному ядру, выбор двух углов и сброс зоны. */
public class MarketPlannerItem extends Item {
    public MarketPlannerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        if (!(context.getLevel() instanceof ServerLevel serverLevel)) return InteractionResult.SUCCESS;
        return PlannerService.useOnBlock(serverLevel, player, context.getClickedPos(), player.isShiftKeyDown());
    }
}
