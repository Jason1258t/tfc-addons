package frontier;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import static frontier.SettlementResidency.Form.*;
import static frontier.Territory.require;

/** The founder assigns mail duty to an existing paid contract. The employer remains unchanged. */
final class MailStaff {
    // Old worlds may still contain explicit assignments on keeper contracts.
    final LinkedHashSet<UUID> posted=new LinkedHashSet<>();
    boolean relief;

    static boolean eligible(SettlementResidency.Person p,UUID owner) {
        return p!=null && p.contract()!=null && PrivatePayroll.logistics(p.profession())
                && (p.form()==MUNICIPAL || p.form()==PRIVATE && owner.equals(p.contract().employer()));
    }

    static Component name(String role) {
        return PrivatePayroll.COURIER.equals(role) ? Component.translatable("frontier.mail.courier")
                : Component.translatable("frontier.mail.keeper");
    }

    private boolean assigned(SettlementResidency.Person p) {
        return PrivatePayroll.COURIER.equals(p.profession()) || posted.contains(p.npc());
    }

    static void requireIdle(boolean delivery,boolean task,boolean lunch) {
        require(!delivery && !task && !lunch,"Дождитесь окончания рейса, поручения или обеда");
    }

    static void transfer(ServerPlayer actor,SettlementRoster.Town town,SettlementResidency.Person expected,String role) {
        var l=actor.serverLevel();
        var c=SettlementService.context(actor,BlockPos.of(town.core()),true);
        require(c.town()==town && actor.getUUID().equals(town.owner()) && eligible(expected,town.owner())
                && expected.equals(town.residence(expected.npc())),"Обновите список курьеров");
        var id=expected.npc();
        requireIdle(CourierJob.pending(l,id),WarehouseVisit.pending(l,id) || LandDevelopment.pending(l,id),
                KeeperLunch.pending(l,id) || MunicipalLunch.pending(l,id));
        var found=EasyNpcBridge.find(id,l);
        require(found.ok() && found.handle()!=null && EasyNpcBridge.owned(SettlementService.identity(l,town,id),l,found.handle()),
                "Дождитесь возвращения работника");
        var npc=EasyNpcBridge.entity(found.handle());
        require(npc!=null && npc.isAlive() && !npc.isRemoved() && !npc.isPassenger() && npc==l.getEntity(id),
                "Работник сейчас недоступен");
        require(!PostalHitch.assigned(npc),"Сначала отцепите тележку курьера");
        if (expected.form()==PRIVATE)
            require(PrivateEmployment.live(l,town,town.privateAccounts.get(id))==npc,"Проверьте рабочий сундук и кассу");
        else require(SettlementService.available(l,town.vacancy(town.resident(id).vacancy())),
                "Проверьте койку и рабочее место");
        c.roster().transferLogistics(town,expected,role);
        ResidentClothes.wear(npc,role);
        if (expected.form()==PRIVATE) npc.setCustomName(name(role));
    }

    int rank(boolean restaurant, boolean food, boolean named, boolean appointed, boolean backup) {
        if (restaurant) return food && named ? 0 : -1;
        if (named) return 1;
        return !appointed || backup ? 2 : -1;
    }

    List<SettlementResidency.Person> candidates(SettlementRoster.Town town, MailRoutes.Trip trip) {
        var staff=town.residences().stream().filter(p->eligible(p,town.owner())).toList();
        if (trip.worker!=null) return staff.stream().filter(p->p.npc().equals(trip.worker)).toList();
        boolean appointed=staff.stream().anyMatch(p->p.form()==MUNICIPAL && assigned(p));
        java.util.function.ToIntFunction<SettlementResidency.Person> rank=p->
                rank(p.form()==PRIVATE,trip.ticket!=null,assigned(p),appointed,relief);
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
