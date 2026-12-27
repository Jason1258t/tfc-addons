package belt;

import java.util.stream.Stream;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.SlotResult;

/** При необязательном Curios загружать этот класс только после проверки ModList. */
public final class CuriosBelts {
    private CuriosBelts() {}

    public static Stream<ItemStack> worn(Player player, BeltItem belt) {
        // Поиск по Item кешируется на тик. Предикат видит смену пояса сразу.
        return CuriosApi.getCuriosInventory(player)
                .stream().flatMap(inv -> inv.findCurios(stack -> stack.is(belt)).stream())
                .map(SlotResult::stack);
    }
}
