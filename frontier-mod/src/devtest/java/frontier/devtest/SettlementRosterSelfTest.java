package frontier.devtest;
import frontier.SettlementRoster;
import frontier.SettlementRoles;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
public final class SettlementRosterSelfTest {
 public static void main(String[] args){
  var book=new SettlementRoster(); UUID owner=UUID.randomUUID(),other=UUID.randomUUID(),npc=UUID.randomUUID();
  long core=p(0,0),core2=p(30,0),bed=p(1,1),bed2=p(2,1),work=p(3,1),cash=p(5,1),cash2=p(31,1),otherBed=p(32,1),otherWork=p(33,1);
  var t=book.ensure(core,owner); var t2=book.ensure(core2,other);
  reject(()->book.ensure(core,other));book.addHome(t,bed);book.addHome(t,bed);book.addHome(t,bed2);check(t.homes().size()==2);
  reject(()->book.addHome(t2,bed));reject(()->book.addHome(t,p(100,100)));book.treasury(t,cash);book.treasury(t2,cash2);
  reject(()->book.addVacancy(t,"artisan",bed,work,"minecraft:barrel",63));
  var v=book.addVacancy(t,"artisan",bed,work,"minecraft:barrel",64);reject(()->book.addVacancy(t,"artisan",bed,otherWork,"minecraft:barrel",128));
  reject(()->book.addVacancy(t,"artisan",bed2,otherWork,"minecraft:barrel",127));reject(()->book.removeHome(t,bed));
  book.addHome(t2,otherBed);var v2=book.addVacancy(t2,"warehouse_keeper",otherBed,otherWork,"minecraft:barrel",64);
  reject(()->book.reserve(t,v.id(),npc,63,0));book.reserve(t,v.id(),npc,64,100);
  reject(()->book.reserve(t,v.id(),UUID.randomUUID(),64,100));reject(()->book.reserve(t2,v2.id(),npc,64,100));
  reject(()->book.transition(t,npc,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.HIRED));
  book.transition(t,npc,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);book.transition(t,npc,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
  book.missing(t,npc,200);book.move(t,v.id(),bed2);check(t.vacancy(v.id()).bed()==bed2&&t.resident(npc).missingSince()==-1);book.removeHome(t,bed);
  reject(()->book.release(t,npc));reject(()->book.closeVacancy(t,v.id()));
  var saved=book.save(new CompoundTag(),null);var restored=SettlementRoster.load(saved,null);var rt=restored.town(core);
  check(!restored.quarantined()&&rt.owner().equals(owner)&&rt.resident(npc).phase()==SettlementRoster.Phase.HIRED&&rt.vacancy(v.id()).bed()==bed2&&rt.treasury()==cash);
  restored.transition(rt,npc,SettlementRoster.Phase.HIRED,SettlementRoster.Phase.RETIRING);restored.release(rt,npc);check(rt.residents().isEmpty());restored.closeVacancy(rt,v.id());restored.removeHome(rt,bed2);check(rt.homes().isEmpty());
  var malformed=saved.copy();malformed.putBoolean("Quarantined",true);var quarantined=SettlementRoster.load(malformed,null);check(quarantined.quarantined());reject(()->quarantined.ensure(p(10,10),UUID.randomUUID()));
  check(SettlementRoles.get().dailyWageSpur==64&&SettlementRoster.required(3)==192);
  System.out.println("FRONTIER SETTLEMENT ROSTER SELFTEST PASS");
 }
 private static long p(int x,int z){return new BlockPos(x,70,z).asLong();}
 private static void reject(Runnable r){try{r.run();throw new AssertionError("expected rejection");}catch(IllegalArgumentException|IllegalStateException expected){}}
 private static void check(boolean b){if(!b)throw new AssertionError("settlement contract");}
}
