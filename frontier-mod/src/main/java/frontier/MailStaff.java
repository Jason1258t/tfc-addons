package frontier;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import static frontier.SettlementResidency.Form.*;
import static frontier.Territory.require;

/** The founder assigns mail duty to an existing paid contract. The employer remains unchanged. */
final class MailStaff {
    final LinkedHashSet<UUID> posted=new LinkedHashSet<>();
    boolean relief;

    static boolean eligible(SettlementResidency.Person p,UUID owner) {
        return p!=null && p.contract()!=null && "warehouse_keeper".equals(p.profession())
                && (p.form()==MUNICIPAL || p.form()==PRIVATE && owner.equals(p.contract().employer()));
    }

    int rank(boolean restaurant, boolean food, boolean named, boolean appointed, boolean backup) {
        if (restaurant) return food && named ? 0 : -1;
        if (named) return 1;
        return !appointed || backup ? 2 : -1;
    }

    List<SettlementResidency.Person> candidates(SettlementRoster.Town town, MailRoutes.Trip trip) {
        var staff=town.residences().stream().filter(p->eligible(p,town.owner())).toList();
        if (trip.worker!=null) return staff.stream().filter(p->p.npc().equals(trip.worker)).toList();
        boolean appointed=staff.stream().anyMatch(p->p.form()==MUNICIPAL && posted.contains(p.npc()));
        java.util.function.ToIntFunction<SettlementResidency.Person> rank=p->
                rank(p.form()==PRIVATE,trip.ticket!=null,posted.contains(p.npc()),appointed,relief);
        return staff.stream().filter(p->rank.applyAsInt(p)>=0)
                .sorted(java.util.Comparator.comparingInt(rank)).toList();
    }

    static MailStaff forTown(MailRoutes book,SettlementRoster.Town town) {
        var a=book.address(town.owner(),town.id());
        return a==null?new MailStaff():a.staff;
    }

    void save(CompoundTag n) {
        if (posted.isEmpty() && !relief) return;
        var ids=new ListTag();
        for (var id:posted) { var row=new CompoundTag(); row.putUUID("Npc",id); ids.add(row); }
        n.put("MailStaff",ids);
        n.putBoolean("Relief",relief);
    }

    void load(CompoundTag n) {
        if (!n.contains("MailStaff")) return;
        for (var entry:SettlementData.rows(n,"MailStaff",MailRoutes.LIMIT)) {
            var id=((CompoundTag)entry).getUUID("Npc");
            require(!LandBook.NONE.equals(id) && posted.add(id),"Проверьте назначение курьера");
        }
        relief=n.getBoolean("Relief");
    }
}
