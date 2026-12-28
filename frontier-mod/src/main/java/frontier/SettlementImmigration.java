package frontier;

import frontier.SettlementResidency.Person;
import frontier.SettlementResidency.Stage;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.jetbrains.annotations.Nullable;

/** One town, server thread. Interest is transient, consent and the import barrier are durable. */
final class SettlementImmigration {
    static final String OWNER="FrontierFarmOwner";
    private final Set<UUID> interested=new HashSet<>();
    private int cursor;

    static void requireEmpty(boolean empty,CompoundTag data) {
        if (!empty || data.contains(OWNER))
            throw new IllegalArgumentException("нужен пустой рабочий сундук без метки хозяйства");
    }

    static void stamp(CompoundTag data,UUID npc) {
        if (data.contains(OWNER)) throw new IllegalArgumentException("сундук уже размечен");
        data.putUUID(OWNER,npc);
    }

    static boolean owns(CompoundTag data,UUID npc) {
        return data.hasUUID(OWNER) && data.getUUID(OWNER).equals(npc);
    }

    void forget(UUID npc) { interested.remove(npc); }

    @Nullable Person next(SettlementRoster.Town town) {
        var pending=town.settlers().stream().filter(p->p.stage()!=Stage.SETTLED).toList();
        if (pending.isEmpty()) return null;
        if (cursor>=pending.size()) cursor=0;
        return pending.get(cursor++);
    }

    interface Arrival {
        /** A safe, loaded place with a live market and a verified work chest. */
        boolean ready();
        void spawn();
        /** Only the already existing, live, matching identity can complete an interrupted arrival. */
        boolean confirmed();
    }

    void observe(SettlementRoster roster,SettlementRoster.Town town,Person p,long now,Arrival arrival) {
        if (p.stage()==Stage.SETTLED || town.settler(p.npc())!=p) return;
        if (p.stage()==Stage.APPROVED) {
            if (!arrival.ready()) {
                forget(p.npc());
                return;
            }
            // Two successive positive observations. A restart loses interest, never consent or identity.
            if (interested.add(p.npc())) return;
            forget(p.npc());
            p=roster.advance(town,p,Stage.ARRIVING,now);
            arrival.spawn();
        }
        if (arrival.confirmed()) roster.advance(town,p,Stage.SETTLED,now);
    }
}
