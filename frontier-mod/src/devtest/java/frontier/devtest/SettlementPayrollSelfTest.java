package frontier.devtest;
import frontier.PayrollPlan;
import frontier.TreasuryReceipts;
import frontier.SettlementPayroll;
import frontier.SettlementRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import static frontier.SettlementPayroll.Outcome.*;
import static frontier.SettlementPayroll.Reason.*;
import static frontier.SettlementPayroll.Status.*;
/** Exact Numismatics change, one settlement per game day, unpaid debt and leaving, closed ledger, restart proof by the chunk copy. */
public final class SettlementPayrollSelfTest {
 private static final long WAGE=64;private static final int SUN=0,CROWN=1,COG=2,SPROCKET=3,BEVEL=4,SPUR=5;
 public static void main(String[] args){
  if(SettlementRoles.get().dailyWageSpur!=WAGE||SettlementRoles.get().maxUnpaidDays!=2)throw new AssertionError("policy");
  plan(64,coins(COG,1),take(COG,1));plan(64,coins(SPROCKET,3,BEVEL,2),take(SPROCKET,3,BEVEL,2));plan(64,coins(SPROCKET,1,BEVEL,1,SPUR,40),take(SPROCKET,1,BEVEL,1,SPUR,40));
  plan(64,coins(COG,1,CROWN,1,SPUR,64),take(COG,1));plan(128,coins(COG,2,SPUR,64),take(COG,2));plan(128,coins(COG,1,SPUR,94),take(COG,1,SPUR,64));plan(64,coins(CROWN,1,SPUR,64),take(SPUR,64));
  plan(64,coins(CROWN,1),null);plan(64,coins(CROWN,1,SPUR,30),null);plan(64,coins(SUN,2,CROWN,3,SPUR,63),null);plan(64,coins(),null);plan(128,coins(COG,1,SPUR,30),null);plan(192,coins(COG,1,SPUR,94),null);plan(65,coins(COG,1,SPUR,3),take(COG,1,SPUR,1));
  bruteForce();reject(()->PayrollPlan.plan(0,coins(COG,1)));reject(()->PayrollPlan.plan(64,new long[3]));reject(()->PayrollPlan.value(new int[]{1}));
  long core=p(0),other=p(40);UUID a=UUID.randomUUID(),b=UUID.randomUUID(),c=UUID.randomUUID(),d=UUID.randomUUID(),e=UUID.randomUUID(),f=UUID.randomUUID();
  var book=new SettlementPayroll();book.open(core,a,100);
  check(book.settle(core,a,100,WAGE,2,64L)==SKIPPED,"hiring day is already settled");
  check(book.settle(core,a,101,WAGE,2,64L)==PAID&&book.account(a).settledDay()==101&&book.account(a).paidTotal()==64&&book.account(a).rev()==1&&book.account(a).lastPaidRev()==1&&book.paidTotal(core)==64,"first wage day");
  check(book.settle(core,a,101,WAGE,2,64L)==SKIPPED&&book.settle(core,a,99,WAGE,2,64L)==SKIPPED&&book.paidTotal(core)==64,"same day and rolled-back clock never settle twice");
  check(book.settle(core,a,102,WAGE,2,null)==UNPAID&&book.account(a).streak()==1&&book.account(a).owed()==64&&book.account(a).unpaidTotal()==64&&book.account(a).lastPaidRev()==1,"unpaid day records debt");
  check(book.settle(core,a,103,WAGE,2,null)==LEAVE&&book.account(a).owed()==128&&book.account(a).reason()==LEFT_UNPAID,"second unpaid day: resident leaves");
  book.release(core,Set.of());check(book.account(a).status()==CLOSED&&book.account(a).owed()==0&&book.account(a).reason()==LEFT_UNPAID&&book.writtenOff(core)==128,"left debt is written off, never minted");
  check(book.settle(core,a,104,WAGE,2,64L)==SKIPPED&&book.paidTotal(core)==64,"closed account cannot be paid");
  book.open(core,b,100);book.settle(core,b,101,WAGE,2,null);reject(()->book.settle(core,b,102,WAGE,2,64L));
  check(book.settle(core,b,102,WAGE,2,128L)==PAID&&book.account(b).owed()==0&&book.account(b).streak()==0&&book.account(b).paidTotal()==128,"funded day pays wage and owed debt together");
  book.open(core,d,100);book.settle(core,d,101,WAGE,2,null);check(book.settle(core,d,107,WAGE,2,null)==LEAVE&&book.account(d).streak()==2&&book.account(d).owed()==128,"inactive days are not caught up");
  book.open(core,e,100);check(book.settle(core,e,105,WAGE,2,64L)==PAID&&book.account(e).paidTotal()==64,"skipped days are not charged");
  book.open(core,f,-1);check(book.settle(core,f,0,WAGE,2,64L)==PAID,"account without a hire day settles at once");reject(()->book.open(core,UUID.randomUUID(),-2));
  reject(()->book.open(core,f,100));check(book.settle(other,a,105,WAGE,2,64L)==SKIPPED&&book.settle(core,c,105,WAGE,2,64L)==SKIPPED,"other town or unknown resident is never settled");
  var saved=book.save(new CompoundTag(),null);var restored=SettlementPayroll.load(saved,null);var r=restored.account(a);
  check(!restored.quarantined()&&restored.accounts(core).size()==5&&r.status()==CLOSED&&r.reason()==LEFT_UNPAID&&restored.account(b).paidTotal()==128&&restored.paidTotal(core)==book.paidTotal(core)&&restored.writtenOff(core)==128,"ledger NBT keeps accounts and totals");
  check(restored.settle(core,e,106,WAGE,2,64L)==PAID&&restored.paidTotal(core)==book.paidTotal(core)+64,"restored ledger settles exactly the next day");
  var flag=saved.copy();flag.putBoolean("Quarantined",true);malformed(flag);var broken=saved.copy();broken.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).remove("Streak");malformed(broken);
  broken=saved.copy();broken.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).putLong("Rev",-1);malformed(broken);
  broken=saved.copy();broken.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).putString("Status","RICH");malformed(broken);
  broken=saved.copy();broken.getList("Accounts",Tag.TAG_COMPOUND).getCompound(2).putString("Status","CLOSED");malformed(broken); // closed while still owing
  broken=saved.copy();broken.getList("Books",Tag.TAG_COMPOUND).getCompound(0).putLong("Floor",99);malformed(broken);
  broken=saved.copy();var many=new ListTag();for(int i=0;i<=SettlementPayroll.MAX_ACCOUNTS;i++)many.add(saved.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).copy());broken.put("Accounts",many);malformed(broken);
  broken=saved.copy();var twice=new ListTag();twice.add(saved.getList("Accounts",Tag.TAG_COMPOUND).getCompound(1).copy());twice.add(saved.getList("Accounts",Tag.TAG_COMPOUND).getCompound(1).copy());broken.put("Accounts",twice);malformed(broken);
  malformed(new CompoundTag()); // a present file without lists must not be interpreted as a fresh book
  var empty=SettlementPayroll.load(new SettlementPayroll().save(new CompoundTag(),null),null);
  check(!empty.quarantined()&&empty.accounts(core).isEmpty(),"empty ledger with both lists is valid");
  var limits=new SettlementPayroll();for(int i=0;i<SettlementPayroll.MAX_CLOSED_PER_TOWN+3;i++){UUID id=UUID.randomUUID();limits.open(other,id,1);limits.reason(other,id,DIED);limits.release(other,Set.of());}
  var history=new ArrayList<>(limits.accounts(other));check(history.size()==SettlementPayroll.MAX_CLOSED_PER_TOWN&&history.stream().allMatch(x->x.status()==CLOSED&&x.reason()==DIED)&&limits.writtenOff(other)==0,"closed history is bounded and keeps the reason");
  var dismissed=new SettlementPayroll();UUID x=UUID.randomUUID(),y=UUID.randomUUID(),z=UUID.randomUUID();dismissed.open(core,x,1);dismissed.open(core,y,1);dismissed.open(core,z,1);dismissed.reason(core,x,DISMISSED);dismissed.reason(core,y,DIED);dismissed.reason(core,x,DIED);dismissed.release(core,Set.of());
  check(dismissed.account(x).reason()==DISMISSED&&dismissed.account(y).reason()==DIED&&dismissed.account(z).reason()==RELEASED,"first leaving reason wins; unknown departure is RELEASED");
  dismissed.hold(core);check(dismissed.held(core)&&!dismissed.resolve(other)&&dismissed.resolve(core)&&!dismissed.held(core),"held payroll is released explicitly");
  missingEvidence();snapshotRoundtrip();snapshotMalformed();mergeStale();mergeUnproven();mergeRebind();mergeNewerUnpaid();mergeClosed();
  System.out.println("FRONTIER SETTLEMENT PAYROLL SELFTEST PASS");
 }
 /** Exhaustive reference: a plan exists exactly when some multiset of the offered coins sums to the value. */
 private static void bruteForce(){
  var random=new Random(20261226L);
  for(int trial=0;trial<4000;trial++){
   long[] available=new long[6];for(int i=0;i<6;i++)available[i]=random.nextInt(9);int due=1+random.nextInt(260);
   boolean[] reach=new boolean[due+1];reach[0]=true;for(int d=0;d<6;d++)for(int k=0;k<available[d];k++)for(int v=due;v>=PayrollPlan.VALUES[d];v--)if(reach[v-(int)PayrollPlan.VALUES[d]])reach[v]=true;
   int[] plan=PayrollPlan.plan(due,available);
   if(plan==null){if(reach[due])throw new AssertionError("plan missed "+due);}else{if(!reach[due]||PayrollPlan.value(plan)!=due)throw new AssertionError("plan wrong "+due);for(int d=0;d<6;d++)if(plan[d]>available[d])throw new AssertionError("plan overspends");}
  }
  check(PayrollPlan.plan(4096,coins(SUN,1,CROWN,8))==null||PayrollPlan.value(PayrollPlan.plan(4096,coins(SUN,1,CROWN,8)))==4096,"largest denomination");
 }
 private static void missingEvidence(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();
  book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);
  var older=book.snapshot(core,owner);
  book.settle(core,a,9,WAGE,2,64L);book.rebind(core);book.merge(older);
  check(book.account(a).settledDay()==9&&book.paidTotal(core)==128,"stale receipt must not undo debits after rebind");
  long neighbour=p(6);UUID b=UUID.randomUUID();
  book.open(neighbour,b,8);book.settle(neighbour,b,9,WAGE,2,64L);
  var legacy=book.writeSnapshot(older);
  var next=book.writeSnapshot(book.snapshot(neighbour,owner));
  var shared=TreasuryReceipts.replace(legacy,neighbour,next);
  check(TreasuryReceipts.read(shared,core).equals(legacy)&&TreasuryReceipts.read(shared,neighbour).equals(next),"shared chunk preserves legacy and new proofs");
  var cleared=TreasuryReceipts.replace(shared,core,new CompoundTag());
  check(TreasuryReceipts.read(cleared,core)==null&&TreasuryReceipts.read(cleared,neighbour).equals(next),"resolving one town leaves neighbour intact");
  var malformed=book.writeSnapshot(older);malformed.remove("Accounts");rejectSnapshot(malformed);
  var saved=book.save(new CompoundTag(),null);saved.putString("Accounts","broken");malformed(saved);
 }
 private static void snapshotRoundtrip(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);book.settle(core,a,9,WAGE,2,null);
  var snapshot=book.snapshot(core,owner);var read=SettlementPayroll.readSnapshot(book.writeSnapshot(snapshot));
  check(read.equals(snapshot)&&read.rev()==2&&read.accounts().size()==1&&read.paidTotal()==64,"chunk snapshot roundtrip");
  var tag=book.writeSnapshot(snapshot);check(SettlementPayroll.readSnapshot(tag).accounts().getFirst().rev()==2,"snapshot keeps revision");
 }
 private static void snapshotMalformed(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);var tag=book.writeSnapshot(book.snapshot(core,owner));
  var bad=tag.copy();bad.remove("Owner");rejectSnapshot(bad);bad=tag.copy();bad.putLong("Rev",-1);rejectSnapshot(bad);
  bad=tag.copy();bad.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).putString("Status","CLOSED");rejectSnapshot(bad);
  bad=tag.copy();bad.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).putLong("Rev",99);rejectSnapshot(bad);
  bad=tag.copy();var row=bad.getList("Accounts",Tag.TAG_COMPOUND);row.add(row.getCompound(0).copy());rejectSnapshot(bad);
  bad=tag.copy();bad.getList("Accounts",Tag.TAG_COMPOUND).getCompound(0).putLong("Core",p(9));rejectSnapshot(bad);rejectSnapshot(new CompoundTag());
 }
 private static void rejectSnapshot(CompoundTag tag){try{SettlementPayroll.readSnapshot(tag);throw new AssertionError("expected snapshot rejection");}catch(IllegalArgumentException expected){}}
 /** Level data older than the chunk: the proven debit completes the ledger instead of being taken a second time. */
 private static void mergeStale(){
  var live=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID(),b=UUID.randomUUID();live.open(core,a,7);live.open(core,b,7);live.settle(core,a,8,WAGE,2,64L);live.settle(core,b,8,WAGE,2,null);live.settle(core,a,9,WAGE,2,64L);
  var stale=new SettlementPayroll();stale.merge(live.snapshot(core,owner));
  check(stale.account(a).equals(live.account(a))&&stale.account(b).equals(live.account(b))&&stale.paidTotal(core)==128&&!stale.accounts(core).isEmpty(),"chunk copy restores missing accounts");
  var partial=new SettlementPayroll();partial.open(core,a,7);partial.open(core,b,7);partial.settle(core,a,8,WAGE,2,64L);partial.merge(live.snapshot(core,owner));
  check(partial.account(a).equals(live.account(a))&&partial.paidTotal(core)==128,"chunk copy completes a partly stale ledger");
 }
 /** Level data newer than the chunk: a debit the chest never kept is rolled back to the last proven state. */
 private static void mergeUnproven(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);var chunk=book.snapshot(core,owner);book.settle(core,a,9,WAGE,2,64L);
  book.merge(chunk);check(book.account(a).settledDay()==8&&book.account(a).paidTotal()==64&&book.paidTotal(core)==64&&book.account(a).rev()==1,"unproven later debit reverted to the chunk copy");
  var lost=new SettlementPayroll();lost.open(core,a,7);lost.settle(core,a,8,WAGE,2,64L);lost.merge(new SettlementPayroll.Snapshot(core,owner,0,0,List.of()));
  check(lost.held(core)&&lost.account(a).settledDay()==8&&lost.paidTotal(core)==64,"ambiguous missing proof holds instead of replaying the debit");
 }
 private static void mergeRebind(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);book.rebind(core);book.merge(new SettlementPayroll.Snapshot(core,owner,0,0,List.of()));
  check(book.account(a)!=null&&book.account(a).paidTotal()==64&&book.paidTotal(core)==64,"rebound treasury keeps earlier debits as recorded");
  var heldOut=new SettlementPayroll();heldOut.merge(new SettlementPayroll.Snapshot(core,owner,0,0,List.of()));check(heldOut.account(a)==null&&!heldOut.held(core),"empty merge is harmless");
 }
 private static void mergeNewerUnpaid(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);var chunk=book.snapshot(core,owner);book.settle(core,a,9,WAGE,2,null);
  book.merge(chunk);check(book.account(a).settledDay()==9&&book.account(a).streak()==1&&book.account(a).owed()==64&&book.account(a).paidTotal()==64,"newer unpaid day needs no coin proof");
 }
 private static void mergeClosed(){
  var book=new SettlementPayroll();long core=p(5);UUID owner=UUID.randomUUID(),a=UUID.randomUUID();book.open(core,a,7);book.settle(core,a,8,WAGE,2,64L);book.reason(core,a,DIED);book.release(core,Set.of());var closed=book.account(a);book.merge(book.snapshot(core,owner));
  check(book.account(a).equals(closed)&&book.account(a).status()==CLOSED,"closed account survives merge");
 }
 private static long[] coins(Object... pairs){long[] available=new long[6];for(int i=0;i<pairs.length;i+=2)available[((Number)pairs[i]).intValue()]=((Number)pairs[i+1]).longValue();return available;}
 private static int[] take(Object... pairs){int[] take=new int[6];for(int i=0;i<pairs.length;i+=2)take[((Number)pairs[i]).intValue()]=((Number)pairs[i+1]).intValue();return take;}
 private static void plan(long due,long[] available,int[] expected){int[] plan=PayrollPlan.plan(due,available);if(expected==null){if(plan!=null)throw new AssertionError("expected exact-denomination shortage for "+due);}else{if(plan==null||!java.util.Arrays.equals(plan,expected)||PayrollPlan.value(plan)!=due)throw new AssertionError("plan for "+due+" "+java.util.Arrays.toString(plan));}}
 private static void malformed(CompoundTag tag){if(!SettlementPayroll.load(tag,null).quarantined())throw new AssertionError("expected quarantine");var quarantined=SettlementPayroll.load(tag,null);reject(()->quarantined.open(p(1),UUID.randomUUID(),0));}
 private static long p(int x){return new BlockPos(x,70,0).asLong();}
 private static void reject(Runnable r){try{r.run();throw new AssertionError("expected rejection");}catch(IllegalArgumentException|IllegalStateException expected){}}
 private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
}
