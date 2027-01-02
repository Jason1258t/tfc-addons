package frontier;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;

import static frontier.Territory.require;

/** One signed physical anchor, per dimension. Membership is live and is never serialized here. */
final class NetworkLedger extends SettlementData {
    static final int LIMIT=32;
    record Grant(UUID town,UUID owner,BlockPos anchor,String block,UUID seal,UUID irrigation) {
        Grant(UUID town,UUID owner,BlockPos anchor,String block,UUID seal) {
            this(town,owner,anchor,block,seal,null);
        }
        Grant {
            anchor=anchor.immutable();
            require(StorageNetworks.principal(block) && !LandBook.NONE.equals(seal),"Неизвестный контроллер");
            require(irrigation==null || StorageNetworks.tank(block) && !LandBook.NONE.equals(irrigation),
                    "Назначить можно только бак с действующей подписью");
        }
        CompoundTag write() {
            var n=new CompoundTag();
            n.putUUID("Town",town);
            n.putUUID("Owner",owner);
            n.putLong("Anchor",anchor.asLong());
            n.putString("Block",block);
            n.putUUID("Seal",seal);
            if (irrigation!=null) n.putUUID("Irrigation",irrigation);
            return n;
        }
        static Grant read(CompoundTag n) {
            require(n.hasUUID("Town") && n.hasUUID("Owner") && n.hasUUID("Seal"),"Нет подписи контроллера");
            var g=new Grant(n.getUUID("Town"),n.getUUID("Owner"),BlockPos.of(number(n,"Anchor")),
                    n.getString("Block"),n.getUUID("Seal"),n.hasUUID("Irrigation")?n.getUUID("Irrigation"):null);
            require(n.equals(g.write()),"Повреждено разрешение на сеть");
            return g;
        }
        boolean belongs(UUID settlement,UUID actor) {return town.equals(settlement) && owner.equals(actor);}
    }

    private final Map<BlockPos,Grant> grants=new LinkedHashMap<>();
    private long revision;

    static NetworkLedger get(ServerLevel level) {
        require(level.getServer().isSameThread(),"Нужен серверный поток");
        return get(level,"frontier_networks",NetworkLedger::new,(tag,lookup)->load(tag));
    }
    long revision() {mutable();return revision;}
    Grant at(BlockPos anchor) {mutable();return grants.get(anchor);}
    List<Grant> own(UUID town,UUID owner) {
        mutable();
        return grants.values().stream().filter(g->g.belongs(town,owner)).toList();
    }

    private void index(Grant g) {
        require(grants.size()<LIMIT*SettlementRoster.MAX_TOWNS && !grants.containsKey(g.anchor)
                && grants.values().stream().noneMatch(a->a.seal.equals(g.seal) || g.irrigation!=null && g.irrigation.equals(a.irrigation))
                && grants.values().stream().filter(a->a.town.equals(g.town)).count()<LIMIT,
                "Контроллер уже подключён или лимит разрешений исчерпан");
        grants.put(g.anchor,g);
    }

    void change(Grant g,long expected,boolean enable) {
        mutable();
        require(expected==revision && revision<Long.MAX_VALUE,"Откройте свежий осмотр сети");
        if (enable) {
            require(g.irrigation==null,"Сначала подключите бак для общего пользования");
            index(g);
        }
        else require(grants.remove(g.anchor,g),"Разрешение изменилось");
        revision++;
        changed();
    }

    // A designation is narrower than the grant. Revoking either invalidates old valve orders,
    // even if the same physical tank is later approved again.
    void designate(Grant g,long expected,boolean dedicate) {
        mutable();
        require(expected==revision && revision<Long.MAX_VALUE && g.equals(grants.get(g.anchor))
                && StorageNetworks.tank(g.block) && dedicate==(g.irrigation==null),
                "Снова осмотрите бак");
        var id=dedicate?UUID.randomUUID():null;
        grants.put(g.anchor,new Grant(g.town,g.owner,g.anchor,g.block,g.seal,id));
        revision++;
        changed();
    }

    @Override CompoundTag encode(CompoundTag n) {
        n.putLong("Revision",revision);
        var list=new ListTag();
        grants.values().forEach(g->list.add(g.write()));
        n.put("Networks",list);
        return n;
    }

    static NetworkLedger load(CompoundTag tag) {
        var result=new NetworkLedger();
        try {
            header(tag);
            result.revision=number(tag,"Revision");
            for (var entry:rows(tag,"Networks",LIMIT*SettlementRoster.MAX_TOWNS))
                result.index(Grant.read((CompoundTag)entry));
            require(result.revision>=result.grants.size() && result.encode(new CompoundTag()).get("Networks")
                    .equals(tag.get("Networks")),"Повреждён список сетей");
        } catch (RuntimeException bad) {
            result.quarantine(tag,bad);
        }
        return result;
    }
}
