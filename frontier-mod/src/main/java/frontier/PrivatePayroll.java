package frontier;

import frontier.SettlementResidency.Form;
import frontier.SettlementResidency.Person;
import frontier.SettlementRoster.Town;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** One signed contract, one employee wallet. Only plain spurs enter this wallet, one per completed period. */
final class PrivatePayroll {
    static final int STEP=15, PERIOD=375, LIMIT=256;
    static final String ROLE="warehouse_keeper";
    static final String COURIER="courier";
    static boolean logistics(String role) { return ROLE.equals(role) || COURIER.equals(role); }

    static String privateTitle(String role) { return COURIER.equals(role) ? "Частный курьер" : "Частный кладовщик"; }
    enum State { ARRIVING, ACTIVE, RETIRING, CLOSED }

    record Account(Person person, State state, long last, int worked, long paid, long owed, LunchLedger lunches) {
        Account(Person person, State state, long last, int worked, long paid, long owed) {
            this(person,state,last,worked,paid,owed,LunchLedger.EMPTY);
        }
        String title() { return privateTitle(person.profession()); }
        long balance() { return paid-lunches.spent(); }
        Account lunch(LunchLedger next) {
            lunches.requireTransition(next,balance());
            return new Account(person,state,last,worked,paid,owed,next);
        }
        Account {
            if (person.form()!=Form.PRIVATE || !logistics(person.profession())
                    || !"minecraft:chest".equals(person.workBlock()) || last<person.since()
                    || paid<lunches.spent() || lunches.pending() && state!=State.ACTIVE
                    || worked<0 || worked>=PERIOD || paid<0 || owed<0 || owed>1
                    || owed>0 && worked>=STEP || state==State.ARRIVING && (worked!=0 || paid!=0 || owed!=0)
                    || paid>(last-person.since()-worked)/PERIOD-owed || last-person.since()<worked)
                throw new IllegalArgumentException("invalid private account");
        }

        UUID npc() { return person.npc(); }
        UUID employer() { return person.contract().employer(); }
        long cash() { return person.contract().privateChest(); }
        boolean available() { return state==State.ACTIVE && owed==0; }
        boolean retainsCash() { return state!=State.CLOSED || owed!=0; }
        Account transition(State next) {
            if (state==State.CLOSED || next.ordinal()!=state.ordinal()+1)
                throw new IllegalStateException("invalid contract transition");
            if (next==State.RETIRING) lunches.requireDismissal();
            return new Account(person,next,last,worked,paid,owed,lunches);
        }
        // Never bill a gap in observations, even after a game clock jump.
        Account observe(long now,boolean onDuty) {
            if (!available() || now<=last) return this;
            long delta=now-last;
            int ticks=worked+(onDuty && delta<=STEP ? (int)delta : 0);
            if (ticks>=PERIOD) return new Account(person,state,now,ticks-PERIOD,paid,1,lunches);
            return new Account(person,state,now,ticks,paid,0,lunches);
        }
        Account credit() {
            if (owed!=1) throw new IllegalStateException("нет долга");
            return new Account(person,state,last,worked,Math.incrementExact(paid),0,lunches);
        }
        CompoundTag write() {
            var n=SettlementResidency.write(person);
            var row=new CompoundTag();
            row.put("Person",n);
            row.putString("State",state.name());
            row.putLong("Last",last);
            row.putInt("Worked",worked);
            row.putLong("Paid",paid);
            row.putLong("Owed",owed);
            if (!lunches.receipts().isEmpty()) row.put("Lunches",lunches.write());
            return row;
        }
        static Account read(CompoundTag row) {
            var a=new Account(SettlementResidency.read(row.getCompound("Person")),State.valueOf(row.getString("State")),
                    row.getLong("Last"),row.getInt("Worked"),row.getLong("Paid"),row.getLong("Owed"),
                    row.contains("Lunches") ? LunchLedger.read(row.getCompound("Lunches")) : LunchLedger.EMPTY);
            if (!a.write().equals(row)) throw new IllegalArgumentException("invalid private ledger fields");
            return a;
        }
    }

    /** The receipt shares the chest's NBT with the coins. A newer receipt completes a torn journal write. */
    interface Cash {
        long receipt();
        boolean debitOne(long nextReceipt);
    }
    static Account pay(SettlementRoster roster,Town town,Account a,Cash cash) {
        roster.mutable();
        if (roster.town(town.core())!=town || town.privateAccounts.get(a.npc())!=a)
            throw new IllegalStateException("устаревший договор");
        if (a.owed()==0) return a;
        var next=a.credit();
        long proof=cash.receipt();
        if (proof==a.paid()) {
            if (!cash.debitOne(next.paid())) return a;
        } else if (proof!=next.paid()) throw new IllegalStateException("расхождение квитанции");
        if (cash.receipt()!=next.paid()) throw new IllegalStateException("нет подтверждения оплаты");
        return roster.updatePrivate(town,a,next);
    }
}
