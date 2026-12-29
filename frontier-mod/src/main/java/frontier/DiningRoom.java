package frontier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** The proprietor offers service, never authority to spend an employee's wages.
 * Both the dimension register and the actual titled chest must agree. */
public final class DiningRoom extends SettlementData {
    static final String KEY="FrontierDiningRoom";
    private static final int LIMIT=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES;
    record Counter(UUID town,UUID owner,UUID cook,UUID vacancy,BlockPos pot,BlockPos store,UUID seal) {
        Counter {
            pot=pot.immutable();
            store=store.immutable();
            require(!store.equals(pot) && store.getY()==pot.getY() && store.getX()>>4==pot.getX()>>4
                    && store.getZ()>>4==pot.getZ()>>4,"Котелок и прилавок должны находиться рядом");
        }

        CompoundTag write() {
            var n=new CompoundTag();
            n.putUUID("Town",town);
            n.putUUID("Owner",owner);
            n.putUUID("Cook",cook);
            n.putUUID("Vacancy",vacancy);
            n.putUUID("Seal",seal);
            n.putLong("Pot",pot.asLong());
            n.putLong("Store",store.asLong());
            return n;
        }

        static Counter read(CompoundTag n) {
            var c=new Counter(n.getUUID("Town"),n.getUUID("Owner"),n.getUUID("Cook"),n.getUUID("Vacancy"),
                    BlockPos.of(number(n,"Pot")),BlockPos.of(number(n,"Store")),n.getUUID("Seal"));
            require(c.write().equals(n),"Запись об открытии повреждена");
            return c;
        }
    }

    private final Map<BlockPos,Counter> counters=new LinkedHashMap<>();
    private long revision;

    static DiningRoom get(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(level,"frontier_dining",DiningRoom::new,(tag,lookup)->load(tag));
    }

    static List<Counter> list(ServerLevel level,UUID town) {
        var rooms=get(level);
        if (rooms.quarantined()) return List.of();
        return rooms.counters.values().stream().filter(c->town.equals(c.town)).toList();
    }

    static boolean open(ServerLevel level,UUID town,UUID cook,BlockPos store) {
        var rooms=get(level);
        var c=rooms.counters.get(store);
        if (rooms.quarantined() || c==null || !town.equals(c.town) || !cook.equals(c.cook)
                || !level.hasChunkAt(store) || !(level.getBlockEntity(store) instanceof ChestBlockEntity chest)
                || !c.write().equals(chest.getPersistentData().get(KEY))) return false;
        var roster=SettlementRoster.get(level);
        var t=roster.town(town);
        if (roster.quarantined() || t==null || !t.owner().equals(c.owner)) return false;
        var v=t.vacancy(c.vacancy);
        var r=t.resident(cook);
        return v!=null && r!=null && r.phase()==SettlementRoster.Phase.HIRED && r.missingSince()==-1
                && r.vacancy().equals(c.vacancy) && v.role().equals("cook") && v.work()==c.pot.asLong()
                && PrivateEmployment.marker(town,c.owner,store.asLong()).equals(chest.getPersistentData().get(PrivateEmployment.KEY));
    }

    public static long revision(ServerLevel level) {
        var rooms=get(level);
        rooms.mutable();
        return rooms.revision;
    }

    static Counter registered(ServerLevel level,BlockPos store) {
        var rooms=get(level);
        rooms.mutable();
        return rooms.counters.get(store);
    }

    public static void configure(ServerPlayer actor,UUID town,UUID cook,BlockPos store,long expected,boolean start) {
        var level=actor.serverLevel();
        var rooms=get(level);
        rooms.mutable();
        var roster=SettlementRoster.get(level);
        var t=roster.town(town);
        require(t!=null && !roster.quarantined() && t.owner().equals(actor.getUUID())
                && actor.isAlive() && actor.mayBuild() && !actor.isSpectator()
                && actor.distanceToSqr(Vec3.atCenterOf(store))<=36 && level.hasChunkAt(store)
                && level.mayInteract(actor,store) && CourierAccess.permitted(level,actor,new BlockPos[]{store}),
                "Подойдите к своему прилавку");
        if (!(level.getBlockEntity(store) instanceof ChestBlockEntity chest) || !chest.canOpen(actor)
                || !PrivateEmployment.marker(town,t.owner(),store.asLong()).equals(chest.getPersistentData().get(PrivateEmployment.KEY)))
            throw new IllegalArgumentException("Проверьте именной сундук");
        var data=chest.getPersistentData();
        if (!start) {
            require(!KitchenPurchase.locked(level,cook),"Сначала завершите закупку кухни");
            require(!PizzaOrders.reserved(level,cook,store),"Сначала завершите заказ пиццы");
            rooms.stop(town,t.owner(),cook,store,expected);
            data.remove(PizzaTicket.SIGN);
            KitchenPurchase.retire(level,store);
            data.remove(KitchenTarget.KEY);
            data.remove(KEY);
        } else {
            var r=t.resident(cook);
            var v=r==null ? null : t.vacancy(r.vacancy());
            require(v!=null && v.role().equals("cook"),"Выберите работающего повара");
            var point=new Counter(town,t.owner(),cook,v.id(),BlockPos.of(v.work()),store,UUID.randomUUID());
            var b=new KitchenAccess.Binding(point.seal,town,t.owner(),cook,v.id(),BlockPos.of(t.core()),point.pot,store,true);
            var a=KitchenAccess.check(level,b,actor,true);
            require(a!=null && a.store()==chest && !data.contains(KEY),"Сверьте кухню и права на сундук");
            rooms.start(point,expected);
            data.put(KEY,point.write());
        }
        chest.setChanged();
    }

    private void check(long expected) {
        mutable();
        require(expected==revision && revision<Long.MAX_VALUE,"Обновите меню прилавка");
    }

    void start(Counter point,long expected) {
        check(expected);
        add(point);
        revision++;
        changed();
    }

    private void add(Counter point) {
        require(counters.size()<LIMIT && !counters.containsKey(point.store)
                && counters.values().stream().noneMatch(c->c.cook.equals(point.cook)
                || c.pot.equals(point.pot) || c.seal.equals(point.seal)),"Сначала закройте прежний прилавок");
        counters.put(point.store,point);
    }

    void stop(UUID town,UUID owner,UUID cook,BlockPos store,long expected) {
        check(expected);
        var old=counters.get(store);
        require(old!=null && old.town.equals(town) && old.owner.equals(owner) && old.cook.equals(cook),
                "Проверьте прежний прилавок");
        counters.remove(store);
        revision++;
        changed();
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list=new ListTag();
        for (var c:counters.values()) list.add(c.write());
        root.put("Counters",list);
        root.putLong("Revision",revision);
        return root;
    }

    static DiningRoom load(CompoundTag tag) {
        var rooms=new DiningRoom();
        try {
            header(tag);
            rooms.revision=number(tag,"Revision");
            for (var n:rows(tag,"Counters",LIMIT)) rooms.add(Counter.read((CompoundTag)n));
            require(rooms.revision>=rooms.counters.size(),"Проверьте версию реестра кухонь");
        } catch (RuntimeException invalid) { rooms.quarantine(tag,invalid); }
        return rooms;
    }
}
