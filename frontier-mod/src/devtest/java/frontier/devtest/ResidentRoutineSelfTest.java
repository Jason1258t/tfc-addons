package frontier.devtest;
import frontier.*;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.ResidentRoutinePolicy.*;
public final class ResidentRoutineSelfTest {
 public static void main(String[] args){var p=ResidentRoutinePolicy.get();check(p.phase(0).activity()==Activity.FOOD&&p.phase(999).activity()==Activity.FOOD&&p.phase(1000).activity()==Activity.WORK&&p.phase(5500).activity()==Activity.FOOD&&p.phase(6500).activity()==Activity.WORK&&p.phase(9500).activity()==Activity.MARKET&&p.phase(10500).activity()==Activity.LEISURE&&p.phase(11001).activity()==Activity.REST&&p.phase(24000).activity()==Activity.FOOD);check(p.phase(-1).activity()==Activity.REST&&p.phase(-1).day()==-1);var phase=p.phase(1000);var retry=p.retry(phase,null,10);check(p.mayRequest(retry,10));retry=p.requested(retry,10);check(!p.mayRequest(retry,109)&&p.mayRequest(retry,110));retry=p.requested(retry,110);retry=p.requested(retry,210);check(!p.mayRequest(retry,10000));check(p.retry(p.phase(5500),retry,300).requests()==0);
 var d=new ResidentRoutineData();var owner=UUID.randomUUID();var other=UUID.randomUUID();var npc=UUID.randomUUID();long core=new BlockPos(0,70,0).asLong(),core2=new BlockPos(30,70,0).asLong(),point=new BlockPos(3,70,1).asLong();var food=new ResidentRoutineData.Point(point,"minecraft:chest");d.point(core,owner,ResidentRoutineData.PointKind.FOOD,food);reject(()->d.point(core2,other,ResidentRoutineData.PointKind.LEISURE,food));reject(()->d.point(core,other,ResidentRoutineData.PointKind.LEISURE,food));reject(()->d.point(core,owner,ResidentRoutineData.PointKind.LEISURE,new ResidentRoutineData.Point(new BlockPos(90,70,0).asLong(),"minecraft:stone")));
 var observation=new ResidentRoutineData.Observation(npc,core,owner,phase,State.UNREACHABLE,Food.AVAILABLE,point,retry,300);d.observe(observation);var nbt=d.save(new CompoundTag(),null);var copy=ResidentRoutineData.load(nbt,null);check(!copy.quarantined()&&copy.places(core,owner).food().equals(food)&&copy.observation(npc).equals(observation));copy.forget(npc);check(copy.observation(npc)==null);copy.point(core,owner,ResidentRoutineData.PointKind.FOOD,null);check(copy.places(core,owner).food()==null);System.out.println("FRONTIER RESIDENT ROUTINE SELFTEST PASS");}
 private static void reject(Runnable r){try{r.run();throw new AssertionError("expected rejection");}catch(IllegalArgumentException|IllegalStateException expected){}}
 private static void check(boolean b){if(!b)throw new AssertionError("routine rule");}
}
