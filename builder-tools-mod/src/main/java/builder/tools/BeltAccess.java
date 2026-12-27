package builder.tools;

import builder.tools.belt.CuriosBelts;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Работает только надетый пояс; предмет в сумке не включает автоматизацию. */
public final class BeltAccess {
    private BeltAccess() {}
    public static boolean enabled(ItemStack stack) { return BuilderTools.BELT.get().enabled(stack); }
    public static boolean active(Player player) {
        return player.isAlive() && !player.isSpectator()
                && CuriosBelts.worn(player, BuilderTools.BELT.get()).anyMatch(BeltAccess::enabled);
    }
}
