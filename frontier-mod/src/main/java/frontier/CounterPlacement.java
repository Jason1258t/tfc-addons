package frontier;

import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import static frontier.Territory.require;

/** One deliberate placement, via the same protected, physical item use as private-place. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class CounterPlacement {
    private CounterPlacement() {}
    private record Selection(UUID town,BlockPos core,long expires) {}
    private static final WeakHashMap<ServerPlayer,Selection> ARMED=new WeakHashMap<>();

    static void arm(SettlementService.Context c) {
        ARMED.put(c.actor(),new Selection(c.town().id(),c.core().getBlockPos().immutable(),c.level().getGameTime()+1200));
    }
    @SubscribeEvent public static void leave(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) ARMED.remove(player);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) ARMED.remove(player);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void place(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer owner) || event.getHand()!=InteractionHand.MAIN_HAND
                || !owner.isShiftKeyDown() || !owner.getMainHandItem().is(Items.CHEST)) return;
        // Consume before entering the normal useItemOn path, which delivers its own event.
        var request=ARMED.remove(owner);
        if (request==null) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        var level=owner.serverLevel();
        try {
            require(level.getGameTime()<request.expires(),"Время выбора истекло. Снова откройте книгу");
            require(event.getUseItem()!=TriState.FALSE && event.getUseBlock()!=TriState.FALSE
                    && event.getFace()==Direction.UP && owner.canInteractWithBlock(event.getPos(),0),
                    "Выберите верхнюю грань опоры рядом с собой");
            var roster=SettlementRoster.get(level);
            var town=roster.town(request.town());
            require(!roster.quarantined() && town!=null && town.core()==request.core().asLong()
                    && town.owner().equals(owner.getUUID()),"Проверьте владельца поселения");
            var c=SettlementService.context(owner,request.core(),true);
            var pos=event.getPos().above();
            require(c.town()==town && town.residents().stream().anyMatch(r->{
                var v=town.vacancy(r.vacancy());
                if (r.phase()!=SettlementRoster.Phase.HIRED || r.missingSince()!=-1
                        || v==null || !v.role().equals("cook")) return false;
                var pot=BlockPos.of(v.work());
                return pot.getY()==pos.getY() && pot.getX()>>4==pos.getX()>>4 && pot.getZ()>>4==pos.getZ()>>4;
            }),"Выберите место на уровне рабочего котелка в том же чанке");
            PrivateEmployment.placeChest(c,pos);
            event.setCancellationResult(InteractionResult.SUCCESS);
            owner.sendSystemMessage(Component.literal("Именной сундук установлен. Присядьте и нажмите ПКМ по нему с пустыми руками, чтобы открыть меню кухни."));
        } catch (IllegalStateException|IllegalArgumentException ex) {
            owner.sendSystemMessage(Component.literal("Кухня · "+ex.getMessage()));
        }
    }
}
