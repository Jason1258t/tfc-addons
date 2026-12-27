package belt;

import com.mojang.serialization.Codec;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Общий переключатель. Реестр, ключи перевода и действие обычного ПКМ принадлежат аддону. */
public abstract class BeltItem extends Item {
    private final Supplier<DataComponentType<Boolean>> enabled;
    private final String onKey;
    private final String offKey;

    protected BeltItem(Properties properties, Supplier<DataComponentType<Boolean>> enabled, String onKey, String offKey) {
        super(properties.stacksTo(1));
        this.enabled = enabled;
        this.onKey = onKey;
        this.offKey = offKey;
    }

    public static Supplier<DataComponentType<Boolean>> registerEnabled(DeferredRegister.DataComponents components) {
        return components.registerComponentType("enabled", b -> b.persistent(Codec.BOOL).networkSynchronized(ByteBufCodecs.BOOL));
    }

    public final boolean enabled(ItemStack stack) {
        return stack.getOrDefault(enabled.get(), true);
    }

    public final boolean toggle(ItemStack stack) {
        boolean on = !enabled(stack);
        stack.set(enabled.get(), on);
        return on;
    }

    protected final Component status(ItemStack stack, String on, String off) {
        boolean active = enabled(stack);
        return Component.translatable(active ? on : off).withStyle(active ? ChatFormatting.GREEN : ChatFormatting.RED);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack belt = player.getItemInHand(hand);
        if (!player.isShiftKeyDown()) return useBelt(level, player, hand, belt);
        if (!level.isClientSide) {
            player.displayClientMessage(Component.translatable(toggle(belt) ? onKey : offKey), true);
        }
        return InteractionResultHolder.sidedSuccess(belt, level.isClientSide);
    }

    protected InteractionResultHolder<ItemStack> useBelt(Level level, Player player, InteractionHand hand, ItemStack belt) {
        return InteractionResultHolder.pass(belt);
    }
}
