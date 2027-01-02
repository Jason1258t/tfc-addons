package frontier;

import java.util.List;
import java.util.UUID;
import static frontier.DoorSaleContract.*;
import static frontier.DoorSaleBoundary.*;

public final class DoorSaleBoundarySelfTest {
    private static UUID id(long n) { return new UUID(0,n); }
    private static final UUID SELLER=id(3), BUYER=id(4), CONTRACT=id(1), LOT=id(2);
    private static final Terms TERMS=new Terms(CONTRACT, LOT, SELLER, BUYER, "source","door",6,64);
    private static final Authority PERMITTED=new Authority(SELLER,true,true,true,true,true);
    private static final Command RESERVE=new Command(id(5),CONTRACT,LOT,SELLER,0,Action.RESERVE,6,"source","fixture");
    private static final Balances BEFORE=new Balances(9,0,0,0,8,0,400,0,30);
    private static final Balances AFTER=new Balances(3,6,0,0,2,6,16,384,30);
    private static final Observation PROOF=new Observation(CONTRACT,LOT,SELLER,BUYER,"source","door","source",true,true,false,BEFORE,AFTER);
    private static final Receipt STORED=DoorSaleContract.verify(DoorSaleContract.quote(TERMS),RESERVE,PERMITTED,PROOF).receipt();
    private static int checks;
    private static final class Fixture implements Owner {
        Authority auth=PERMITTED;
        Snapshot snapshot=new Snapshot(JournalStatus.RECONCILED,TERMS,List.of());
        int reads, authReads;
        boolean failedRead, failedAuth;
        @Override public Authority authority(UUID actor, Command op) {
            authReads++;
            if (failedAuth) throw new IllegalStateException("permissions offline");
            return auth;
        }
        @Override public Snapshot read(UUID contract) {
            reads++;
            if (failedRead) throw new IllegalStateException("journal offline");
            return snapshot;
        }
    }
    private static void expect(Status status, Decision d) {
        if (d.status()!=status || (status==Status.REPLAY ? !STORED.equals(d.receipt()) : d.receipt()!=null))
            throw new AssertionError("Expected "+status+" got "+d);
        checks++;
    }
    private static void check(boolean value, String what) {
        if (!value) throw new AssertionError(what);
        checks++;
    }
    public static void main(String[] args) {
        Fixture f=new Fixture();
        expect(Status.FORBIDDEN, inspect(f,null,RESERVE));
        expect(Status.FORBIDDEN, inspect(f,BUYER,RESERVE));
        check(f.reads==0 && f.authReads==0,"forged session rejected before lookups");
        expect(Status.UNAVAILABLE, inspect(null,SELLER,RESERVE));
        f.auth=null;
        expect(Status.FORBIDDEN, inspect(f,SELLER,RESERVE));
        f.auth=new Authority(SELLER,true,false,true,true,true);
        expect(Status.FORBIDDEN, inspect(f,SELLER,RESERVE));
        f.auth=new Authority(BUYER,true,true,true,true,true);
        expect(Status.FORBIDDEN, inspect(f,SELLER,RESERVE));
        f.auth=new Authority(SELLER,false,true,true,true,true);
        expect(Status.FORBIDDEN, inspect(f,SELLER,RESERVE));
        check(f.reads==0,"untrusted permission cannot read receipts");
        f.auth=PERMITTED;
        f.failedAuth=true;
        expect(Status.RECONCILE, inspect(f,SELLER,RESERVE));
        f.failedAuth=false;
        f.failedRead=true;
        expect(Status.RECONCILE, inspect(f,SELLER,RESERVE));
        f.failedRead=false;
        expect(Status.BRIDGE_REQUIRED, inspect(f,SELLER,RESERVE));
        expect(Status.BRIDGE_REQUIRED, inspect(f,SELLER,RESERVE));
        check(f.snapshot.receipts().isEmpty(),"no mutation of owner history on repeat");
        f.snapshot=null;
        expect(Status.UNAVAILABLE, inspect(f,SELLER,RESERVE));
        f.snapshot=new Snapshot(JournalStatus.UNAVAILABLE,TERMS,List.of());
        expect(Status.UNAVAILABLE, inspect(f,SELLER,RESERVE));
        f.snapshot=new Snapshot(JournalStatus.RECONCILED,TERMS,null);
        expect(Status.CONFLICT, inspect(f,SELLER,RESERVE));
        f.snapshot=new Snapshot(JournalStatus.RECONCILED,TERMS,List.of(STORED));
        expect(Status.REPLAY, inspect(f,SELLER,RESERVE));
        expect(Status.REPLAY, inspect(f,SELLER,RESERVE));
        f.auth=new Authority(SELLER,true,false,true,true,true);
        expect(Status.FORBIDDEN, inspect(f,SELLER,RESERVE));
        f.auth=PERMITTED;
        var collision=new Command(RESERVE.nonce(),CONTRACT,LOT,SELLER,0,Action.RESERVE,5,"source","fixture");
        expect(Status.CONFLICT, inspect(f,SELLER,collision));
        var stale=new Command(id(6),CONTRACT,LOT,SELLER,0,Action.PICKUP,6,"source","fixture");
        expect(Status.CONFLICT, inspect(f,SELLER,stale));
        var pickup=new Command(id(6),CONTRACT,LOT,SELLER,1,Action.PICKUP,6,"source","fixture");
        expect(Status.BRIDGE_REQUIRED, inspect(f,SELLER,pickup));
        f.snapshot=new Snapshot(JournalStatus.IN_DOUBT,TERMS,List.of(STORED));
        expect(Status.RECONCILE, inspect(f,SELLER,RESERVE));
        expect(Status.RECONCILE, inspect(f,SELLER,pickup));
        var hold=new Command(id(7),CONTRACT,LOT,SELLER,1,Action.HOLD,0,"source","fixture");
        expect(Status.RECONCILE, inspect(f,SELLER,hold));
        f.snapshot=new Snapshot(JournalStatus.IN_DOUBT,TERMS,List.of());
        expect(Status.RECONCILE, inspect(f,SELLER,RESERVE));
        f.snapshot=new Snapshot(JournalStatus.RECONCILED,TERMS,List.of(STORED,STORED));
        expect(Status.RECONCILE, inspect(f,SELLER,RESERVE));
        f.snapshot=new Snapshot(JournalStatus.RECONCILED,new Terms(CONTRACT,id(100),SELLER,BUYER,"source","door",6,64),List.of());
        expect(Status.CONFLICT, inspect(f,SELLER,RESERVE));
        System.out.println("DoorSaleBoundary checks: "+checks+" PASS");
    }
}
