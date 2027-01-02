package frontier;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.PizzaOrderChecks.*;
import static frontier.PrivatePayroll.*;
import static frontier.SettlementRoster.Phase.*;

/** Two independent JVMs, actual settlement journal, no game world or simulated NPC movement. */
public final class StaffChecks {
    static final UUID city=id(610), kitchen=id(611), backup=id(612);
    static long p(int x) { return new BlockPos(x,70,0).asLong(); }
    static void hire(SettlementJournal j,SettlementRoster.Town t,UUID npc,int x,String role) {
        j.roster.addHome(t,p(x));
        var v=j.roster.addVacancy(t,role,p(x),p(x+1),"minecraft:chest",512);
        j.roster.reserve(t,v.id(),npc,512,1);
        j.roster.transition(t,npc,PENDING,INVITED);
        j.atomic(()->{
            j.book.open(t.core(),npc,0);
            j.roster.transition(t,npc,INVITED,HIRED);
        });
        j.book.settle(t.core(),npc,1,64,2,64L);
    }

    static void menu(SettlementResidency.Person keeper) {
        // The supper counter counts clickable text runs, including inherited events.
        var clicks=new java.util.ArrayList<String>();
        SupperMenu.click("Заказать","/frontier-supper order").visit((style,text)->{
            if (style.getClickEvent()!=null) clicks.add(style.getClickEvent().getValue());
            return java.util.Optional.empty();
        },net.minecraft.network.chat.Style.EMPTY);
        check(clicks.equals(List.of("/frontier-supper order")));
        var page=new MailMenu.Page();
        var box=BlockPos.of(p(11));
        var open=new MailMenu.Offer(id(700),"minecraft:overworld",1200,box,id(710),"staff",null,null,0,null,null);
        var back=new MailMenu.Offer(id(701),open.world(),1200,box,open.seal(),"view",null,null,0,null,null);
        page.add(open);
        page.add(back);
        check(page.take(open.nonce())==open);
        var transfer=new MailMenu.Offer(id(702),open.world(),1200,box,open.seal(),"courier",city,null,0,keeper,null);
        page.add(transfer);
        reject(()->page.take(back.nonce()));
        check(page.take(transfer.nonce()).employee().equals(keeper));
        reject(()->page.take(transfer.nonce()));
        var hitch=new MailMenu.Offer(id(703),open.world(),1200,box,open.seal(),"hitch",city,null,0,keeper,id(720));
        page.add(hitch);
        var other=new MailMenu.Page();
        reject(()->other.take(hitch.nonce()));
        check(page.take(hitch.nonce()).cart().equals(id(720)));
        reject(()->page.take(hitch.nonce()));
        for (int mask=1;mask<8;mask++) {
            int busy=mask;
            reject(()->MailStaff.requireIdle((busy&1)!=0,(busy&2)!=0,(busy&4)!=0));
        }
        MailStaff.requireIdle(false,false,false);
    }

    static void seed(SettlementJournal j) {
        var roster=j.roster;
        var town=roster.ensure(p(0),owner);
        roster.treasury(town,p(1));
        hire(j,town,city,2,ROLE);
        hire(j,town,backup,4,ROLE);
        roster.addHome(town,p(6));
        var person=new SettlementResidency.Person(kitchen,p(6),p(7),"minecraft:chest",1,ROLE,
                SettlementResidency.Form.PRIVATE,SettlementResidency.Stage.SETTLED,
                new SettlementResidency.Contract(kitchen,owner,p(8)));
        var initial=roster.signPrivate(town,person);
        check(MailRescue.carrierJob(town,kitchen)==null);
        reject(()->roster.transferLogistics(town,person,COURIER));
        var active=roster.updatePrivate(town,initial,initial.transition(State.ACTIVE));
        check(kitchen.equals(MailRescue.carrierJob(town,kitchen)));
        var paid=new Account(person,State.ACTIVE,401,25,1,0);
        roster.updatePrivate(town,active,paid);
        var keeper=town.residence(city);
        menu(keeper);
        var vacancy=town.resident(city).vacancy();
        var wages=j.book.account(city);
        reject(()->roster.transferLogistics(town,keeper,"cook"));
        roster.missing(town,city,50);
        reject(()->roster.transferLogistics(town,keeper,COURIER));
        roster.missing(town,city,-1);
        var legacy=new MailStaff();
        legacy.posted.add(kitchen);
        var n=new CompoundTag();
        legacy.save(n);
        var restored=new MailStaff();
        restored.load(n);
        check(restored.candidates(town,InboxChecks.dish()).getFirst().equals(person));
        check(!MailStaff.eligible(person,id(613)));
        roster.transferLogistics(town,keeper,COURIER);
        roster.transferLogistics(town,person,COURIER);
        reject(()->roster.transferLogistics(town,person,COURIER));
        reject(()->roster.transferLogistics(town,keeper,ROLE));
        check(town.resident(city).vacancy().equals(vacancy) && town.vacancy(vacancy).role().equals(COURIER));
        check(wages.equals(j.book.account(city)) && keeper.contract().equals(town.residence(city).contract()));
        check(paid.lunches()==town.privateAccounts.get(kitchen).lunches());
        reject(()->roster.updatePrivate(town,paid,paid.observe(416,true)));
        verify(j);
    }

    static void verify(SettlementJournal j) {
        check(!j.roster.quarantined() && !j.book.quarantined());
        var t=j.roster.town(p(0));
        check(t.residences().size()==3 && t.vacancies().size()==2);
        check(MailRescue.carrierJob(t,owner)==null);
        check(MailRescue.carrierJob(t,kitchen).equals(kitchen) && j.book.account(kitchen)==null);
        check(MailRescue.carrierJob(t,city).equals(t.resident(city).vacancy()));
        check(MailRescue.carrierJob(t,backup).equals(t.resident(backup).vacancy()));
        var municipal=t.residence(city);
        check(municipal.profession().equals(COURIER) && municipal.bed()==p(2) && municipal.work()==p(3)
                && municipal.since()==1 && !t.freeHome(p(2)) && j.book.account(city).paidTotal()==64);
        var a=t.privateAccounts.get(kitchen);
        check(a.person().equals(t.residence(kitchen)) && a.person().profession().equals(COURIER)
                && a.cash()==p(8) && a.person().work()==p(7) && a.person().bed()==p(6) && !t.freeHome(p(6)));
        check(a.employer().equals(owner) && a.person().contract().id().equals(kitchen) && a.last()==401
                && a.paid()==1 && a.balance()==1 && a.worked()==25 && a.observe(416,true).worked()==40);
        var staff=new MailStaff();
        var parcel=InboxChecks.parcel();
        check(staff.candidates(t,parcel).equals(List.of(municipal)));
        check(staff.candidates(t,InboxChecks.dish()).equals(List.of(a.person(),municipal)));
        staff.relief=true;
        check(staff.candidates(t,parcel).equals(List.of(municipal,t.residence(backup))));
        staff.relief=false;
        parcel.worker=backup;
        check(staff.candidates(t,parcel).equals(List.of(t.residence(backup))));
        var dest=BlockPos.of(p(12));
        check(CourierAccess.employment(t,j.book,owner,city,dest)==null);
        check(CourierAccess.employment(t,j.book,owner,kitchen,dest)==null);
        check(CourierAccess.lunch(t,j.book,owner,kitchen,dest)!=null);
    }

    public static void main(String[] args) {
        MailChecks.bootstrap();
        var j=new SettlementJournal(Path.of(args[1]),"minecraft:overworld",new SettlementRoster(),new SettlementPayroll());
        if (args[0].equals("seed")) seed(j);
        else {
            verify(j);
            var t=j.roster.town(p(0));
            for (var npc:List.of(city,kitchen)) {
                j.roster.transferLogistics(t,t.residence(npc),ROLE);
                check(CourierAccess.employment(t,j.book,owner,npc,BlockPos.of(p(12)))!=null);
            }
            check(t.privateAccounts.get(kitchen).worked()==25 && j.book.account(city).paidTotal()==64);
            hire(j,t,id(615),10,COURIER);
            check(new MailStaff().candidates(t,InboxChecks.parcel()).equals(List.of(t.residence(id(615)))));
        }
        System.out.println("PASS staff "+args[0]+" checks="+checks);
    }
}
