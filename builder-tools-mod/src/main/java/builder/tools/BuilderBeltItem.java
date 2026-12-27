package builder.tools;

import builder.tools.belt.BeltItem;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

public final class BuilderBeltItem extends BeltItem {
    public BuilderBeltItem(Properties properties) {
        super(properties, BuilderTools.ENABLED, "builder_tools.on", "builder_tools.off");
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(status(stack, "builder_tools.on", "builder_tools.off"));
        lines.add(Component.translatable("builder_tools.tooltip.equip").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("builder_tools.tooltip.refill").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("builder_tools.tooltip.tool").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("builder_tools.tooltip.toggle").withStyle(ChatFormatting.DARK_AQUA));
    }
}
