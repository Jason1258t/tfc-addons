package frontier;

import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;

import static frontier.Territory.require;

/** One short-lived proposal belongs to this open book. Only the server chooses its drawing and materials. */
final class WarehouseAgreement {
    private WarehouseAgreement() {}
    record Offer(UUID town,UUID id,BlockPos corner,Direction front,String wood,UUID worker,long nonce,long expires) {
        boolean accepting() { return worker!=null; }
    }
    private static final List<Direction> FACES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);

    static void review(ServerPlayer actor,BlockPos core,WarehousePlan.Booking booking,CompoundTag card) {
        var c=WarehousePlan.access(actor,core);
        var plan=Territory.get(c.level()).warehouse(c.town().id(),actor.getUUID(),booking.id());
        boolean signed=plan.wood()!=null;
        card.putBoolean("Signed",signed);
        WarehouseCanopy.describe(actor,plan.corner,plan.front,plan.wood(),card);
        card.putString("Terms",signed?"Стройте по смете. Оставьте сундуки пустыми":
                "Свои материалы. Принимает строитель за ставку 64 spur/день");
        if (!(actor.containerMenu instanceof FactoriaCoreMenu menu)) return;
        menu.warehouseOffer=null;
        if (!menu.corePos().equals(core) || !menu.stillValid(actor) || !card.contains("WoodId")
                || card.getInt("Samples")!=WarehousePlan.SIZE || !card.getList("Faults",Tag.TAG_COMPOUND).isEmpty()
                || (signed ? !card.getBoolean("Ready") : plan.started())) return;
        UUID worker=null;
        if (signed) {
            try {
                worker=WarehouseVisit.select(c,booking.id()).worker();
                card.putString("Terms","Строитель "+worker.toString().substring(0,8)+" · в счёт дневной ставки, без доплаты");
            } catch (IllegalArgumentException|IllegalStateException unavailable) {
                card.putString("Terms",String.valueOf(unavailable.getMessage()));
                return;
            }
        }
        long nonce=UUID.randomUUID().getLeastSignificantBits();
        menu.warehouseOffer=new Offer(c.town().id(),booking.id(),plan.corner,plan.front,card.getString("WoodId"),
                worker,nonce,c.level().getGameTime()+1200);
        card.putLong("Signature",nonce);
    }

    static boolean matches(Offer o,LandBook.Request q,UUID town,long now) {
        return o!=null && o.expires()>=now && o.nonce()!=0 && o.nonce()==q.revision()
                && o.id().equals(q.id()) && o.town().equals(town) && o.corner().equals(q.first())
                && q.choice()==FACES.indexOf(o.front())
                && q.action()==(o.accepting()?LandBook.Action.ACCEPT_CANOPY:LandBook.Action.PERMIT_CANOPY);
    }

    static String act(Context context,BlockPos core,LandBook.Request q) {
        var actor=context.actor();
        require(actor.containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)actor.containerMenu;
        var offer=menu.warehouseOffer;
        menu.warehouseOffer=null;
        var c=WarehousePlan.access(actor,core);
        var town=c.town().id();
        require(menu.containerId==q.menu() && menu.corePos().equals(core) && menu.stillValid(actor)
                && matches(offer,q,town,c.level().getGameTime()),"Обновите смету навеса");
        var land=Territory.get(c.level());
        var plan=land.warehouse(town,actor.getUUID(),q.id());
        require(plan.corner.equals(offer.corner()) && plan.front==offer.front(),"Изменилась площадка");
        if (offer.accepting()) {
            var report=WarehouseBuildInspection.inspect(c,q.id(),plan,offer.wood());
            require(report.ready(),"Площадка изменилась. Проверьте навес");
            WarehouseVisit.send(c,WarehouseVisit.select(c,q.id()),offer.worker());
            return "Строитель вызван. Оставьте проход и оба сундука свободными";
        }
        require(plan.wood()==null && !plan.started(),"Смета уже подписана или начаты работы");
        var bill=new CompoundTag();
        WarehouseCanopy.describe(actor,plan.corner,plan.front,null,bill);
        require(offer.wood().equals(bill.getString("WoodId")),"Изменилась порода. Снова откройте смету");
        var now=new ArrayList<CompoundTag>(WarehousePlan.SIZE);
        var site=WarehouseSite.inspect(c,plan.corner,plan.front,q.id(),now);
        require(site.clear(),site.summary());
        land.signWarehouse(town,actor.getUUID(),q.id(),offer.wood(),now);
        return "Смета подписана. Поставьте блоки по чертежу";
    }
}
