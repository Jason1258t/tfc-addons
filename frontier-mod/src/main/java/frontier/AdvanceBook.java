package frontier;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import static frontier.Territory.require;

/** A review belongs to one open menu and one hire, even if the order of the roster changes. */
final class AdvanceBook {
    record Offer(UUID person, UUID vacancy,long hired,long nonce,long expires,int wage) {
        boolean matches(LandBook.Request request,SettlementRoster.Resident resident,long now) {
            return request.action()==LandBook.Action.ADVANCE && person.equals(request.id())
                    && resident!=null && resident.phase()==SettlementRoster.Phase.HIRED
                    && person.equals(resident.npc()) && vacancy.equals(resident.vacancy())
                    && hired==resident.invitedAt() && now<expires && nonce==request.revision()
                    && request.choice()>0 && request.choice()<=wage;
        }
    }
    private AdvanceBook() {}

    static String page(SettlementService.Context c,LandBook.Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.advanceOffer;
        menu.advanceOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()),"Снова откройте книгу");
        var people=c.town().residents().stream().filter(r->r.phase()==SettlementRoster.Phase.HIRED
                && c.town().vacancy(r.vacancy())!=null).toList();
        out.putInt("Employees",people.size());
        var now=c.level().getGameTime();
        boolean issue=q.action()==LandBook.Action.ADVANCE;
        if (issue) require(offer!=null && offer.matches(q,c.town().resident(q.id()),now),
                "Сначала проверьте договор и сумму аванса");
        if (people.isEmpty()) {
            require(!issue,"Договор изменился");
            return "";
        }
        int index=issue?people.indexOf(c.town().resident(q.id())):Math.floorMod(q.choice(),people.size());
        require(index>=0,"Договор изменился");
        var r=people.get(index);
        var post=c.town().vacancy(r.vacancy());
        out.putInt("EmployeeIndex",index);
        out.putUUID("Employee",r.npc());
        out.putString("Role",SettlementRoles.get().labels().getOrDefault(post.role(),post.role()));
        out.putLong("Work",post.work());
        var pay=MunicipalAdvance.view(c,r.npc());
        if (issue) {
            require(pay.available() && pay.wage()==offer.wage(),"Условия договора изменились");
            pay=MunicipalAdvance.issue(c,r.npc(),q.choice());
        } else if (pay.available()) {
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.advanceOffer=new Offer(r.npc(),r.vacancy(),r.invitedAt(),nonce,now+1200,pay.wage());
            out.putLong("Offer",nonce);
        }
        out.putInt("Wage",pay.wage());
        out.putInt("Advanced",pay.advanced());
        out.putInt("Remaining",pay.remaining());
        out.putInt("Price",RestaurantCounter.PRICE);
        return "";
    }
}
