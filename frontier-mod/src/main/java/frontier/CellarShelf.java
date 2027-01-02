package frontier;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.IItemHandler;

/** Firmalife shelves have no title. A territory boundary alone never discloses a stack. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class CellarShelf {
    private static final String TFC="net.dries007.tfc.";
    private static final String HIDDEN="Запас скрыт. Лично положите свою партию без меток на пустую полку и повторите осмотр. "
            +"После нового входа, выгрузки полки или смены партии нужна новая закладка";
    private static final Map<BlockEntity,Deposit> pending=new WeakHashMap<>();
    private static final Map<BlockEntity,Witness> known=new WeakHashMap<>();
    private record Deposit(ServerPlayer actor,UUID town,InteractionHand hand,ItemStack held,CompoundTag content) {}
    private record Witness(WeakReference<ServerPlayer> actor,UUID town,WeakReference<ItemStack> item,CompoundTag content) {}
    private CellarShelf() {}

    private static boolean isShelf(BlockEntity be) {
        return be!=null && !be.isRemoved() && be.getClass().getName()
                .equals("com.eerussianguy.firmalife.common.blockentities.FoodShelfBlockEntity");
    }

    static boolean supported(Level level,BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockState(pos).getBlock().getClass().getName()
                .equals("com.eerussianguy.firmalife.common.blocks.FoodShelfBlock");
    }

    static BlockEntity at(ServerLevel level,BlockPos pos) {
        if (!supported(level,pos)) return null;
        var be=level.getBlockEntity(pos);
        return isShelf(be)?be:null;
    }

    private static ItemStack slot(BlockEntity shelf) throws ReflectiveOperationException {
        var inv=(IItemHandler)shelf.getClass().getMethod("getInventory").invoke(shelf);
        if (inv.getSlots()!=1) throw new IllegalStateException("unknown shelf");
        return inv.getStackInSlot(0);
    }

    /** Compare every component except the TFC age and the three traits Firmalife changes in use(). */
    private static CompoundTag identity(ServerLevel level,BlockEntity shelf,ItemStack stack)
            throws ReflectiveOperationException {
        if (stack.isEmpty() || stack.has(DataComponents.CUSTOM_DATA) || stack.has(DataComponents.CUSTOM_NAME)) return null;
        var copy=KitchenReadiness.detached(level,stack);
        var tag=(CompoundTag)copy.save(level.registryAccess());
        var food=tag.getCompound("components").getCompound("tfc:food");
        if (!food.contains("creation_date",Tag.TAG_LONG)) return null;
        food.remove("creation_date");
        if (food.contains("traits")) {
            var traits=food.getList("traits",Tag.TAG_STRING);
            var possible=(Set<?>)shelf.getClass().getMethod("getPossibleTraits").invoke(shelf);
            for (var trait:possible) {
                var name=((Holder<?>)trait).getRegisteredName();
                traits.removeIf(key->name.equals(key.getAsString()));
            }
            if (traits.isEmpty()) food.remove("traits");
        }
        return tag;
    }

    /** Observers never cancel interaction, consume a stack or write persistent shelf data. */
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void before(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var shelf=at(level,event.getPos());
        if (shelf==null) return;
        known.remove(shelf);
        pending.remove(shelf);
        if (!(event.getEntity() instanceof ServerPlayer actor) || !actor.isAlive() || actor.isSpectator()
                || !actor.mayBuild() || event.getItemStack().isEmpty()) return;
        try {
            var id=Territory.get(level).townAt(event.getPos());
            var town=id==null ? null : SettlementRoster.get(level).town(id);
            if (town==null || !town.owner().equals(actor.getUUID()) || !slot(shelf).isEmpty()) return;
            var held=event.getItemStack();
            var content=identity(level,shelf,held);
            if (content!=null) pending.put(shelf,new Deposit(actor,id,event.getHand(),held,content));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            pending.remove(shelf);
        }
    }

    @SubscribeEvent public static void after(ServerTickEvent.Post event) {
        if (pending.isEmpty()) return;
        for (var shelf:new ArrayList<>(pending.keySet())) {
            var deposit=pending.remove(shelf);
            if (deposit==null || !isShelf(shelf) || !(shelf.getLevel() instanceof ServerLevel level)
                    || level.getServer()!=event.getServer() || deposit.actor.serverLevel()!=level
                    || !deposit.held.isEmpty() || !deposit.actor.getItemInHand(deposit.hand).isEmpty()) continue;
            try {
                var stack=slot(shelf);
                if (deposit.content.equals(identity(level,shelf,stack))) {
                    known.put(shelf,new Witness(new WeakReference<>(deposit.actor),deposit.town,
                            new WeakReference<>(stack),deposit.content));
                    deposit.actor.displayClientMessage(Component.literal(CellarCommand.HINT),true);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                known.remove(shelf);
            }
        }
    }

    static Component describe(SettlementService.Context c,BlockEntity shelf) throws ReflectiveOperationException {
        var proof=known.get(shelf);
        if (proof==null || proof.actor.get()!=c.actor() || !proof.town.equals(c.town().id()))
            return Component.literal(HIDDEN);
        var stack=slot(shelf);
        if (proof.item.get()!=stack || !proof.content.equals(identity(c.level(),shelf,stack))) {
            known.remove(shelf);
            return Component.literal(HIDDEN);
        }
        // Even a freshness read on the original TFC component can change its date to -4.
        var copy=KitchenReadiness.detached(c.level(),stack);
        var api=Class.forName(TFC+"common.component.food.FoodCapability");
        var type=Class.forName(TFC+"common.component.food.IFood");
        var food=api.getMethod("get",ItemStack.class).invoke(null,copy);
        if (food==null) return Component.literal(HIDDEN);
        var line=Component.translatable(copy.getDescriptionId()).append(" × "+copy.getCount()+" · ");
        if ((boolean)type.getMethod("isRotten").invoke(food)) return line.append("испорчено");
        float rate=(float)type.getMethod("getDecayDateModifier").invoke(food);
        if ((long)type.getMethod("getCreationDate").invoke(food)<0 || !Float.isFinite(rate) || rate<=0)
            return line.append("срок не определён");
        var clock=Class.forName(TFC+"util.calendar.Calendars").getField("SERVER").get(null);
        var calendar=Class.forName(TFC+"util.calendar.ICalendar");
        long remaining=(long)type.getMethod("getRottenDate").invoke(food)-(long)calendar.getMethod("getTicks").invoke(clock);
        if (remaining<=0) return line.append("срок не определён");
        // ICalendar.getTimeDelta reads TFCConfig.CLIENT for intervals of a day or more.
        // Use the server calendar's tick rate and units, including custom day lengths.
        long ticks=(long)calendar.getMethod("getFixedCalendarTicksFromTick",long.class).invoke(clock,remaining);
        long day=calendar.getField("CALENDAR_TICKS_IN_DAY").getInt(null);
        long hour=calendar.getField("CALENDAR_TICKS_IN_HOUR").getInt(null);
        if (ticks<=0 || day<=0 || hour<=0) return line.append("срок по календарю не определён");
        long minutes=ticks%hour*60/hour;
        var left=ticks>=day ? ticks/day+" дн. "+ticks%day/hour+" ч."
                : ticks>=hour ? ticks/hour+" ч. "+minutes+" мин." : minutes>0 ? minutes+" мин." : "меньше минуты";
        var trait=shelf.getClass().getMethod("getFoodTrait").invoke(shelf);
        boolean stored=(boolean)api.getMethod("hasTrait",ItemStack.class,Holder.class).invoke(null,copy,trait);
        return line.append("до порчи ").append(left)
                .append(stored?" · эффект полки применён":" · эффект полки не подтверждён");
    }
}
