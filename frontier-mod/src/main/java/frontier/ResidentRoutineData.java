package frontier;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;
/** Only destinations and observed route state; no inventory or wage effects. */
public final class ResidentRoutineData extends SettlementData {
 public enum PointKind { FOOD, LEISURE }
 public record Point(long pos,String block) {public Point{if(net.minecraft.resources.ResourceLocation.tryParse(block)==null)throw new IllegalArgumentException("block");}}
 public record Places(UUID owner,@Nullable Point food,@Nullable Point leisure){}
 public record Observation(UUID npc,long core,UUID owner,ResidentRoutinePolicy.Phase phase,ResidentRoutinePolicy.State state,ResidentRoutinePolicy.Food food,@Nullable Long target,ResidentRoutinePolicy.Retry retry,long observedAt){}
 private final Map<Long,Places> places=new LinkedHashMap<>();
 private final Map<UUID,Observation> observed=new LinkedHashMap<>();
 public static ResidentRoutineData get(ServerLevel level){return get(level,"frontier_resident_routines",ResidentRoutineData::new,ResidentRoutineData::load);}
 public Places places(long core,UUID owner){var p=places.get(core);return p!=null&&p.owner.equals(owner)?p:new Places(owner,null,null);}
 public Observation observation(UUID npc){return observed.get(npc);}
 public Set<UUID> observedIds(){return Set.copyOf(observed.keySet());}
 public void point(long core,UUID owner,PointKind kind,@Nullable Point point){
  mutable();var p=places.get(core);if(p!=null&&!p.owner.equals(owner))throw new IllegalArgumentException("routine owner mismatch");if(p==null&&places.size()>=SettlementRoster.MAX_TOWNS)throw new IllegalArgumentException("routine town limit");
  if(point!=null){BlockPos c=BlockPos.of(core),t=BlockPos.of(point.pos);if(Math.abs((long)c.getX()-t.getX())>64||Math.abs((long)c.getZ()-t.getZ())>64||Math.abs((long)c.getY()-t.getY())>32)throw new IllegalArgumentException("routine point beyond settlement");for(var e:places.entrySet()){var v=e.getValue();if((v.food!=null&&v.food.pos==point.pos&&(e.getKey()!=core||kind!=PointKind.FOOD))||(v.leisure!=null&&v.leisure.pos==point.pos&&(e.getKey()!=core||kind!=PointKind.LEISURE)))throw new IllegalArgumentException("routine point already claimed");}}
  p=places(core,owner);Places next=kind==PointKind.FOOD?new Places(owner,point,p.leisure):new Places(owner,p.food,point);if(next.food==null&&next.leisure==null)places.remove(core);else places.put(core,next);setDirty();
 }
 public void observe(Observation o){mutable();if(o.observedAt<0||o.retry==null||!o.phase.equals(o.retry.phase())||(!observed.containsKey(o.npc)&&observed.size()>=SettlementRoster.MAX_TOWNS*SettlementRoster.RECORD_LIMIT))throw new IllegalArgumentException("observation bounds");if(!o.equals(observed.put(o.npc,o)))setDirty();}
 public void forget(UUID id){mutable();if(observed.remove(id)!=null)setDirty();}
 @Override CompoundTag encode(CompoundTag root){ListTag ps=new ListTag();places.forEach((c,p)->{CompoundTag n=new CompoundTag();n.putLong("Core",c);n.putUUID("Owner",p.owner);putPoint(n,"Food",p.food);putPoint(n,"Leisure",p.leisure);ps.add(n);});root.put("Points",ps);ListTag os=new ListTag();for(var o:observed.values()){CompoundTag n=new CompoundTag();n.putUUID("Npc",o.npc);n.putLong("Core",o.core);n.putUUID("Owner",o.owner);n.putString("Activity",o.phase.activity().name());n.putInt("Index",o.phase.index());n.putLong("Day",o.phase.day());n.putString("State",o.state.name());n.putString("Food",o.food.name());if(o.target!=null)n.putLong("Target",o.target);n.putInt("Requests",o.retry.requests());n.putLong("NextAt",o.retry.nextAt());n.putLong("ObservedAt",o.observedAt);os.add(n);}root.put("Observed",os);return root;}
 private static void putPoint(CompoundTag n,String key,Point p){if(p!=null){CompoundTag q=new CompoundTag();q.putLong("Pos",p.pos);q.putString("Block",p.block);n.put(key,q);}}
 private static Point readPoint(CompoundTag n,String key) {
  if(!n.contains(key))return null;
  var q=n.getCompound(key);
  if(q.getString("Block").isBlank())throw new IllegalArgumentException("missing point block");
  return new Point(number(q,"Pos"),q.getString("Block"));
 }
 public static ResidentRoutineData load(CompoundTag root,HolderLookup.Provider lookup) {
  var d=new ResidentRoutineData();
  try {
   header(root);
   for(Tag item:rows(root,"Points",SettlementRoster.MAX_TOWNS)) {
    var n=(CompoundTag)item;
    long c=number(n,"Core");
    UUID owner=n.getUUID("Owner");
    var food=readPoint(n,"Food");
    var leisure=readPoint(n,"Leisure");
    if(d.places.containsKey(c)||(food==null&&leisure==null))throw new IllegalArgumentException("invalid routine places");
    if(food!=null)d.point(c,owner,PointKind.FOOD,food);
    if(leisure!=null)d.point(c,owner,PointKind.LEISURE,leisure);
   }
   for(Tag item:rows(root,"Observed",SettlementRoster.MAX_TOWNS*SettlementRoster.RECORD_LIMIT)) {
    var n=(CompoundTag)item;
    UUID id=n.getUUID("Npc");
    if(d.observed.containsKey(id)||!n.contains("Index",Tag.TAG_INT)||!n.contains("Requests",Tag.TAG_INT))
     throw new IllegalArgumentException("invalid observation");
    var phase=new ResidentRoutinePolicy.Phase(ResidentRoutinePolicy.Activity.valueOf(n.getString("Activity")),n.getInt("Index"),number(n,"Day"));
    var retry=new ResidentRoutinePolicy.Retry(phase,n.getInt("Requests"),number(n,"NextAt"));
    if(phase.index()<0||phase.index()>=16||retry.requests()>5)throw new IllegalArgumentException("routine phase");
    d.observe(new Observation(id,number(n,"Core"),n.getUUID("Owner"),phase,ResidentRoutinePolicy.State.valueOf(n.getString("State")),
      ResidentRoutinePolicy.Food.valueOf(n.getString("Food")),n.contains("Target")?number(n,"Target"):null,retry,number(n,"ObservedAt")));
   }
  } catch(RuntimeException invalid) {
   d=new ResidentRoutineData();
   d.quarantine(root,invalid);
  }
  d.setDirty(false);
  return d;
 }
}
