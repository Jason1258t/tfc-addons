package frontier.devtest;

import frontier.DoorSaleContract;
import frontier.DoorSaleContract.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** No Minecraft, clock, account or world is modified; explicit fixture observations only. */
public final class DoorSaleContractSelfTest {
    private static final UUID CONTRACT = id(1), LOT = id(2), SELLER = id(3), BUYER = id(4), CARRIER = id(5);
    private static final Terms TERMS = new Terms(CONTRACT, LOT, SELLER, BUYER, "source", "door", 6, 64);
    private static final Authority BOTH = new Authority(SELLER, true, true, true, true, true);
    private static final Authority BUY_SIGN = new Authority(SELLER, true, true, false, true, false);
    private static final Authority NO_PARTIAL = new Authority(SELLER, true, true, true, true, false);
    private static final Authority REVOKED = new Authority(SELLER, true, false, true, true, true);
    private static final Balances INITIAL = b(9,0,0,0,8,0,400,0,30);
    private static final Balances RESERVED = b(3,6,0,0,2,6,16,384,30);
    private static final Balances CARRYING = b(3,0,6,0,2,6,16,384,30);
    private static final Balances PARTIAL = b(3,0,2,4,2,2,16,128,286);
    private static final Balances FINISHED = b(3,0,0,6,2,0,16,0,414);
    private static final Balances RETURNED = b(5,0,0,4,4,0,144,0,286);
    private static int checks;

    private static UUID id(long n) { return new UUID(0,n); }
    private static Balances b(int seller, int reserve, int cargo, int delivered, int freeSpace, int bookedSpace,
                              long buyer, long hold, long sellerMoney) {
        return new Balances(seller,reserve,cargo,delivered,freeSpace,bookedSpace,buyer,hold,sellerMoney);
    }
    private static Command command(int nonce, State state, Action a, int qty, String address) {
        return new Command(id(nonce),CONTRACT,LOT,SELLER,state.revision(),a,qty,address,"fixture");
    }
    private static Observation proof(String address, Balances before, Balances after, boolean move) {
        return new Observation(CONTRACT,LOT,SELLER,BUYER,"source","door",address,true,true,move,before,after);
    }
    private static Result run(State s, int nonce, Action a, int n, String address, Authority auth,
                              Balances before, Balances after, boolean move) {
        return DoorSaleContract.verify(s,command(nonce,s,a,n,address),auth,proof(address,before,after,move));
    }
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }
    private static void reject(String label,Runnable operation) {
        try { operation.run(); } catch (IllegalArgumentException | ArithmeticException expected) { checks++; return; }
        throw new AssertionError("Accepted invalid operation: " + label);
    }
    private static void reconcile(Balances b) {
        check((long)b.sellerFree()+b.reservedGoods()+b.cargo()+b.acceptedForContract()==9,"goods conservation");
        check(b.buyerFreeSpur()+b.heldSpur()+b.sellerFreeSpur()==430,"money conservation");
        check(b.capacityFree()+b.reservedCapacity()+b.acceptedForContract()==8,"space conservation");
    }

    public static void main(String[] args) {
        State quote = DoorSaleContract.quote(TERMS);
        check(quote.phase()==Phase.QUOTED && quote.revision()==0 && quote.held()==0,"quote is not a debit");
        reject("self-sale",()->new Terms(CONTRACT,LOT,SELLER,SELLER,"source","door",6,64));
        reject("pilot quantity bound",()->new Terms(CONTRACT,LOT,SELLER,BUYER,"source","door",100,64));
        reject("price overflow",()->new Terms(CONTRACT,LOT,SELLER,BUYER,"source","door",6,Long.MAX_VALUE));
        reject("same address",()->new Terms(CONTRACT,LOT,SELLER,BUYER,"source","source",6,64));
        Command reserveOp = command(11,quote,Action.RESERVE,6,"source");
        Observation reserveProof = proof("source",INITIAL,RESERVED,false);
        reject("no buyer signature",()->DoorSaleContract.verify(quote,reserveOp,new Authority(SELLER,true,true,true,false,false),reserveProof));
        reject("no seller signature",()->DoorSaleContract.verify(quote,reserveOp,BUY_SIGN,reserveProof));
        reject("revoked actor",()->DoorSaleContract.verify(quote,reserveOp,REVOKED,reserveProof));
        reject("unknown actor",()->DoorSaleContract.verify(quote,reserveOp,new Authority(null,true,true,true,true,true),reserveProof));
        reject("wrong actor",()->DoorSaleContract.verify(quote,reserveOp,new Authority(CARRIER,true,true,true,true,true),reserveProof));
        reject("missing evidence",()->DoorSaleContract.verify(quote,reserveOp,BOTH,null));
        reject("mirror is not money",()->DoorSaleContract.verify(quote,reserveOp,BOTH,
                new Observation(CONTRACT,LOT,SELLER,BUYER,"source","door","source",true,false,false,INITIAL,RESERVED)));
        reject("unverified lot/address",()->DoorSaleContract.verify(quote,reserveOp,BOTH,
                new Observation(CONTRACT,LOT,SELLER,BUYER,"source","door","source",false,true,false,INITIAL,RESERVED)));
        reject("wrong lot",()->DoorSaleContract.verify(quote,reserveOp,BOTH,
                new Observation(CONTRACT,id(99),SELLER,BUYER,"source","door","source",true,true,false,INITIAL,RESERVED)));
        reject("wrong parties",()->DoorSaleContract.verify(quote,reserveOp,BOTH,
                new Observation(CONTRACT,LOT,CARRIER,BUYER,"source","door","source",true,true,false,INITIAL,RESERVED)));
        reject("wrong address",()->DoorSaleContract.verify(quote,reserveOp,BOTH,proof("station",INITIAL,RESERVED,false)));
        reject("wrong source binding",()->DoorSaleContract.verify(quote,reserveOp,BOTH,
                new Observation(CONTRACT,LOT,SELLER,BUYER,"wrong","door","source",true,true,false,INITIAL,RESERVED)));
        reject("wrong receiver binding",()->DoorSaleContract.verify(quote,reserveOp,BOTH,
                new Observation(CONTRACT,LOT,SELLER,BUYER,"source","wrong","source",true,true,false,INITIAL,RESERVED)));
        reject("only 383 money",()->run(quote,12,Action.RESERVE,6,"source",BOTH,b(9,0,0,0,8,0,383,0,30),RESERVED,false));
        reject("only five available",()->run(quote,12,Action.RESERVE,6,"source",BOTH,b(5,0,0,0,8,0,400,0,30),RESERVED,false));
        reject("only five capacity",()->run(quote,12,Action.RESERVE,6,"source",BOTH,b(9,0,0,0,5,0,400,0,30),RESERVED,false));
        reject("ghost escrow",()->run(quote,12,Action.RESERVE,6,"source",BOTH,INITIAL,b(3,6,0,0,2,6,400,384,30),false));
        reject("reservation not deducted from stock",()->run(quote,12,Action.RESERVE,6,"source",BOTH,INITIAL,b(9,6,0,0,2,6,16,384,30),false));
        reject("reserved space not deducted",()->run(quote,12,Action.RESERVE,6,"source",BOTH,INITIAL,b(3,6,0,0,8,6,16,384,30),false));
        Result reservedResult = DoorSaleContract.verify(quote,reserveOp,BOTH,reserveProof);
        State reserved = reservedResult.state();
        check(!reservedResult.replay() && reserved.phase()==Phase.RESERVED && reserved.held()==384,"6x64 hold");
        check(reserved.reserved()==6 && reserved.paid()==0,"quantity held, no sale");
        reconcile(RESERVED);
        Result retry = DoorSaleContract.verify(reserved,reserveOp,BOTH,null);
        check(retry.replay() && retry.state()==reserved && retry.receipt().equals(reservedResult.receipt()),"exact retry returns prior receipt");
        reject("nonce conflict",()->DoorSaleContract.verify(reserved,new Command(id(11),CONTRACT,LOT,SELLER,0,Action.RESERVE,5,"source","fixture"),BOTH,null));
        reject("parallel stale revision",()->DoorSaleContract.verify(reserved,new Command(id(13),CONTRACT,LOT,SELLER,0,Action.RESERVE,6,"source","fixture"),BOTH,reserveProof));
        reject("second reserve",()->run(reserved,13,Action.RESERVE,6,"source",BOTH,INITIAL,RESERVED,false));
        reject("pickup without actual move",()->run(reserved,21,Action.PICKUP,6,"source",BOTH,RESERVED,CARRYING,false));
        reject("pickup copies goods",()->run(reserved,21,Action.PICKUP,6,"source",BOTH,RESERVED,b(3,6,6,0,2,6,16,384,30),true));
        State carrying = run(reserved,21,Action.PICKUP,6,"source",BOTH,RESERVED,CARRYING,true).state();
        check(carrying.phase()==Phase.IN_TRANSIT && carrying.cargo()==6 && carrying.paid()==0,"transport not sale");
        reconcile(CARRYING);
        reject("pay at station",()->run(carrying,31,Action.ACCEPT,4,"station",BOTH,CARRYING,PARTIAL,true));
        reject("partial lacks separate approval",()->run(carrying,31,Action.ACCEPT,4,"door",NO_PARTIAL,CARRYING,PARTIAL,true));
        reject("partial seller absent",()->run(carrying,31,Action.ACCEPT,4,"door",BUY_SIGN,CARRYING,PARTIAL,true));
        reject("partial actual move absent",()->run(carrying,31,Action.ACCEPT,4,"door",BOTH,CARRYING,PARTIAL,false));
        reject("part payment duplicates money",()->run(carrying,31,Action.ACCEPT,4,"door",BOTH,CARRYING,b(3,0,2,4,2,2,16,384,286),true));
        reject("partial overdelivery",()->run(carrying,31,Action.ACCEPT,7,"door",BOTH,CARRYING,PARTIAL,true));
        reject("stale before state",()->run(carrying,31,Action.ACCEPT,4,"door",BOTH,PARTIAL,PARTIAL,true));
        Result partial = run(carrying,31,Action.ACCEPT,4,"door",BOTH,CARRYING,PARTIAL,true);
        State part = partial.state();
        check(part.accepted()==4 && part.cargo()==2 && part.held()==128 && part.paid()==256,"4/6 partial sale 256/128");
        reconcile(PARTIAL);
        State restored = DoorSaleContract.restore(TERMS,part.receipts());
        check(restored.revision()==part.revision() && restored.phase()==part.phase() && restored.held()==128 && restored.paid()==256,"receipt restart preserves balance");
        check(DoorSaleContract.verify(restored,partial.receipt().command(),BOTH,null).replay(),"replay after restore");
        // Reordered or forged receipt state cannot be restored.
        List<Receipt> corrupt = new ArrayList<>(part.receipts());
        Receipt p = corrupt.getLast();
        corrupt.set(corrupt.size()-1,new Receipt(p.command(),p.authority(),p.observation(),p.phase(),p.reserved(),p.cargo(),p.accepted(),p.cancelled(),p.held(),257));
        reject("tampered receipt",()->DoorSaleContract.restore(TERMS,corrupt));
        reject("duplicate receipt",()->DoorSaleContract.restore(TERMS,List.of(reservedResult.receipt(),reservedResult.receipt())));
        reject("reordered journal",()->DoorSaleContract.restore(TERMS,List.of(partial.receipt(),reservedResult.receipt())));
        State complete = run(restored,32,Action.ACCEPT,2,"door",BUY_SIGN,PARTIAL,FINISHED,true).state();
        check(complete.phase()==Phase.CLOSED && complete.paid()==384 && complete.held()==0,"full sale closes at door");
        reconcile(FINISHED);
        reject("closed duplicate payment new nonce",()->run(complete,33,Action.ACCEPT,2,"door",BOTH,PARTIAL,FINISHED,true));
        // A rejected or unknown act never creates goods or proceeds; HOLD has no event proof or delta.
        reject("hold with purported transfer",()->DoorSaleContract.verify(part,command(40,part,Action.HOLD,0,"station"),BOTH,proof("station",PARTIAL,RETURNED,true)));
        reject("revoked actor cannot hold",()->DoorSaleContract.verify(part,command(40,part,Action.HOLD,0,"station"),REVOKED,null));
        State held = DoorSaleContract.verify(part,command(40,part,Action.HOLD,0,"station"),BOTH,null).state();
        check(held.phase()==Phase.HELD && held.paid()==256 && held.held()==128 && held.cargo()==2,"unknown retains both reservations");
        reject("repeated hold with new nonce",()->DoorSaleContract.verify(held,command(43,held,Action.HOLD,0,"station"),BOTH,null));
        State heldReloaded=DoorSaleContract.restore(TERMS,held.receipts());
        check(heldReloaded.phase()==Phase.HELD && heldReloaded.held()==128 && heldReloaded.cargo()==2,"held outcome restored");
        reject("cancel in transit recreates goods",()->run(held,41,Action.CANCEL_RESERVED,2,"source",BOTH,PARTIAL,RETURNED,false));
        reject("return without actual goods",()->run(held,41,Action.RETURN_AND_CANCEL,2,"source",BOTH,PARTIAL,RETURNED,false));
        reject("return at wrong location",()->run(held,41,Action.RETURN_AND_CANCEL,2,"door",BOTH,PARTIAL,RETURNED,true));
        reject("return hold missing buyer signature",()->run(held,41,Action.RETURN_AND_CANCEL,2,"source",new Authority(SELLER,true,true,true,false,false),PARTIAL,RETURNED,true));
        Result returned = run(held,41,Action.RETURN_AND_CANCEL,2,"source",BOTH,PARTIAL,RETURNED,true);
        check(returned.state().phase()==Phase.CLOSED && returned.state().cancelled()==2 && returned.state().held()==0 && returned.state().paid()==256,"actual return frees 128 not accepted proceeds");
        check(DoorSaleContract.verify(returned.state(),returned.receipt().command(),BOTH,null).replay(),"return retry not refund twice");
        reconcile(RETURNED);
        State cancel = run(reserved,42,Action.CANCEL_RESERVED,6,"source",BOTH,RESERVED,INITIAL,false).state();
        check(cancel.phase()==Phase.CLOSED && cancel.cancelled()==6 && cancel.held()==0 && cancel.paid()==0,"before pickup cancellation");
        reject("manual acceptance at source",()->run(reserved,51,Action.MANUAL_ACCEPT,6,"source",BOTH,RESERVED,FINISHED,true));
        reject("manual path while already in transit",()->run(carrying,51,Action.MANUAL_ACCEPT,6,"door",BOTH,CARRYING,FINISHED,true));
        reject("manual without actual goods",()->run(reserved,51,Action.MANUAL_ACCEPT,6,"door",BOTH,RESERVED,FINISHED,false));
        State manual = run(reserved,51,Action.MANUAL_ACCEPT,6,"door",BOTH,RESERVED,FINISHED,true).state();
        check(manual.accepted()==6 && manual.phase()==Phase.CLOSED && manual.paid()==384,"manual route same sale, not rail proof");
        Balances manualPartial=b(3,2,0,4,2,2,16,128,286);
        reject("manual partial not signed",()->run(reserved,52,Action.MANUAL_ACCEPT,4,"door",NO_PARTIAL,RESERVED,manualPartial,true));
        State partialManual=run(reserved,52,Action.MANUAL_ACCEPT,4,"door",BOTH,RESERVED,manualPartial,true).state();
        check(partialManual.reserved()==2 && partialManual.accepted()==4 && partialManual.paid()==256 && partialManual.held()==128,"manual partial keeps the same sale");
        reconcile(manualPartial);
        State manualCancel=run(partialManual,53,Action.CANCEL_RESERVED,2,"source",BOTH,manualPartial,RETURNED,false).state();
        check(manualCancel.phase()==Phase.CLOSED && manualCancel.accepted()==4 && manualCancel.cancelled()==2 && manualCancel.paid()==256,"manual retained amount releases once");
        // The rejected operations leave the original immutable snapshots untouched.
        check(quote.revision()==0 && reserved.revision()==1 && carrying.revision()==2 && part.revision()==3,"no mutation on reject");
        System.out.println("R2 #1257 contract fixture: " + checks + "/" + checks + " PASS");
    }
}
