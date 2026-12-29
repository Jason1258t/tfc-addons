package frontier;

import frontier.CourierOrder.Port;
import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** The holder of both chests personally admits one delivered lot. The keeper never visits the till. */
public final class KitchenPantry {
    public record View(String item,int count,long date,long token) {}
    private record Plan(DiningRoom.Counter point,CourierOrder order,KitchenLot lot,ChestBlockEntity source,
                        ChestBlockEntity store,int slot) {}
    private record Offer(long token,long until,UUID seal,UUID order,KitchenLot lot,int slot,
                         WeakReference<ChestBlockEntity> source,WeakReference<ChestBlockEntity> store) {
        boolean matches(Plan plan,long now) {
            return now<until && seal.equals(plan.point.seal()) && order.equals(plan.order.id)
                    && lot.equals(plan.lot) && slot==plan.slot && source.get()==plan.source && store.get()==plan.store;
        }
    }

    record Visit(DiningRoom.Counter point,long until) {}
    private static final WeakHashMap<ServerPlayer,Visit> VISITS=new WeakHashMap<>();
    private static final WeakHashMap<ServerPlayer,Offer> OFFERS=new WeakHashMap<>();
    private KitchenPantry() {}

    static void clear(ServerPlayer owner) {
        VISITS.remove(owner);
        OFFERS.remove(owner);
    }

    static void select(ServerPlayer owner,DiningRoom.Counter point) {
        clear(owner);
        VISITS.put(owner,new Visit(point,owner.serverLevel().getGameTime()+1200));
    }

    static Visit take(ServerPlayer owner) { return VISITS.remove(owner); }

    static View inspect(ServerPlayer owner,BlockPos from,Visit visit) {
        var level=owner.serverLevel();
        var point=visit.point();
        require(level.getGameTime()<visit.until() && point.equals(DiningRoom.registered(level,point.store())),
                "Снова выберите прилавок в книге");
        return inspect(owner,from,point.store());
    }

    private static void reachable(ServerPlayer owner,BlockPos pos) {
        var level=owner.serverLevel();
        var point=Vec3.atCenterOf(pos);
        require(owner.distanceToSqr(point)<=36 && level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null
                && level.getWorldBorder().isWithinBounds(pos) && level.mayInteract(owner,pos),
                "Подойдите к обоим сундукам");
        var hit=level.clip(new ClipContext(owner.getEyePosition(),point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,owner));
        require(hit.getType()==HitResult.Type.BLOCK && pos.equals(hit.getBlockPos()),"Откройте прямой доступ к обоим сундукам");
    }

    private static Plan plan(ServerPlayer owner,BlockPos from,BlockPos store) {
        var level=owner.serverLevel();
        require(level.getServer().isSameThread() && owner.isAlive() && owner.mayBuild() && !owner.isSpectator()
                && !store.equals(from) && from.getY()==store.getY() && from.getX()>>4==store.getX()>>4
                && from.getZ()>>4==store.getZ()>>4,"Нужны разные сундуки на одном уровне в одном чанке");
        reachable(owner,from);
        reachable(owner,store);
        var point=DiningRoom.registered(level,store);
        require(point!=null && point.owner().equals(owner.getUUID())
                && DiningRoom.open(level,point.town(),point.cook(),store),"Укажите свой открытый прилавок");
        var roster=SettlementRoster.get(level);
        var town=roster.town(point.town());
        var core=BlockPos.of(town.core());
        var b=new KitchenAccess.Binding(point.seal(),town.id(),point.owner(),point.cook(),point.vacancy(),
                core,point.pot(),store,true);
        var a=KitchenAccess.check(level,b,owner,true);
        require(a!=null && a.store().canOpen(owner) && KitchenJob.free(level,a,b),
                "Проверьте доступ к кухне и завершите её текущий заказ");
        var tray=a.store().getPersistentData().getCompound(RestaurantCounter.KEY);
        require(!tray.hasUUID("Meal") || !KeeperLunch.serving(level,town,tray.getUUID("Meal")),
                "Дождитесь возврата миски");
        var book=CourierJob.book(level);
        require(!book.occupied(from) && !book.occupied(store),"Дождитесь завершения рейса");
        var order=book.inbound(town.id(),owner.getUUID(),from);
        require(order!=null && order.b.core().equals(core) && order.b.founder().equals(owner.getUUID())
                && CourierAccess.dedicated(roster,ResidentRoutineData.get(level),order.b),
                "Нужна отдельная кладовая с муниципальной поставкой");
        ChestBlockEntity source;
        if (WarehouseSupply.at(level,from)!=null) source=WarehouseSupply.connected(owner,town.id(),from);
        else {
            TerritoryGuard.storage(owner,town.id(),from,false);
            source=SettlementService.farmChest(level,from,owner);
            require(Territory.get(level).chest(town.id(),owner.getUUID(),from,false)!=null
                    && source.getPersistentData().getAllKeys().equals(java.util.Set.of(CourierOrder.KEY)),
                    "Нужна отдельная кладовая без чужих меток");
        }
        var lot=order.lot(new Port(source));
        int slot=lot.destination(source,a.store(),level.registryAccess());
        return new Plan(point,order,lot,source,a.store(),slot);
    }

    private static View view(Plan plan,long token) {
        String item=plan.lot.image().getString("id").equals("tfc:food/carrot")?"Морковь":"Капуста";
        return new View(item,plan.lot.count(),plan.lot.date(),token);
    }

    public static View inspect(ServerPlayer owner,BlockPos from,BlockPos store) {
        var level=owner.serverLevel();
        require(level.getServer().isSameThread(),"Нужен серверный поток");
        clear(owner);
        var plan=plan(owner,from,store);
        long token;
        do token=UUID.randomUUID().getLeastSignificantBits(); while (token==0);
        OFFERS.put(owner,new Offer(token,level.getGameTime()+1200,plan.point.seal(),plan.order.id,plan.lot,plan.slot,
                new WeakReference<>(plan.source),new WeakReference<>(plan.store)));
        return view(plan,token);
    }

    public static View accept(ServerPlayer owner,BlockPos from,BlockPos store,long token) {
        var level=owner.serverLevel();
        require(level.getServer().isSameThread(),"Нужен серверный поток");
        var offer=OFFERS.remove(owner);
        require(offer!=null && offer.token==token,"Повторите осмотр поставки");
        var plan=plan(owner,from,store);
        require(offer.matches(plan,level.getGameTime()),"Поставка или место приёмки изменились. Повторите осмотр");
        var port=new Port(plan.source);
        // Both containers and the spent marker share one chunk. In a split save either side bars replay.
        CourierJob.book(level).setDirty();
        plan.order.claim(port,plan.lot);
        plan.lot.transfer(plan.source,plan.store,plan.slot,level.registryAccess());
        port.mark(plan.order.id,"KitchenReceived");
        return view(plan,0);
    }
}
