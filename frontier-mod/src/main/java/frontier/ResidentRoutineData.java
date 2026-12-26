package frontier;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;
/** Only destinations and observed route state; no inventory or wage effects. */
public final class ResidentRoutineData extends SavedData {
 private static final SavedData.Factory<ResidentRoutineData> FACTORY=new SavedData.Factory<>(ResidentRoutineData::new,ResidentRoutineData::load);
 public enum PointKind { FOOD, LEISURE }
 public record Point(long pos,String block) {public Point{if(net.minecraft.resources.ResourceLocation.tryParse(block)==null)throw new IllegalArgumentException("block");}}
 public record Places(UUID owner,@Nullable Point food,@Nullable Point leisure){}
 public record Observation(UUID npc,long core,UUID owner,ResidentRoutinePolicy.Phase phase,ResidentRoutinePolicy.State state,ResidentRoutinePolicy.Food food,@Nullable Long target,ResidentRoutinePolicy.Retry retry,long observedAt){}
 private final Map<Long,Places> places=new LinkedHashMap<>();
 private final Map<UUID,Observation> observed=new LinkedHashMap<>();
 private boolean quarantined;
 public static ResidentRoutineData get(ServerLevel level){return level.getDataStorage().computeIfAbsent(FACTORY,"frontier_resident_routines");}
 public boolean quarantined(){return quarantined;}
 public Places places(long core,UUID owner){var p=places.get(core);return p!=null&&p.owner.equals(owner)?p:new Places(owner,null,null);}
 public Observation observation(UUID npc){return observed.get(npc);}
 public Set<UUID> observedIds(){return Set.copyOf(observed.keySet());}
 public void point(long core,UUID owner,PointKind kind,@Nullable Point point){
  mutable();var p=places.get(core);if(p!=null&&!p.owner.equals(owner))throw new IllegalArgumentException("routine owner mismatch");if(p==null&&places.size()>=SettlementRoster.MAX_TOWNS)throw new IllegalArgumentException("routine town limit");
  if(point!=null){BlockPos c=BlockPos.of(core),t=BlockPos.of(point.pos);if(Math.abs((long)c.getX()-t.getX())>64||Math.abs((long)c.getZ()-t.getZ())>64||Math.abs((long)c.getY()-t.getY())>32)throw new IllegalArgumentException("routine point beyond settlement");for(var e:places.entrySet()){var v=e.getValue();if((v.food!=null&&v.food.pos==point.pos&&(e.getKey()!=core||kind!=PointKind.FOOD))||(v.leisure!=null&&v.leisure.pos==point.pos&&(e.getKey()!=core||kind!=PointKind.LEISURE)))throw new IllegalArgumentException("routine point already claimed");}}
  p=places(core,owner);Places next=kind==PointKind.FOOD?new Places(owner,point,p.leisure):new Places(owner,p.food,point);if(next.food==null&&next.leisure==null)places.remove(core);else places.put(core,next);setDirty();
 }
 public void observe(Observation o){mutable();if(o.observedAt<0||o.retry==null||!o.phase.equals(o.retry.phase())||(!observed.containsKey(o.npc)&&observed.size()>=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES))throw new IllegalArgumentException("observation bounds");if(!o.equals(observed.put(o.npc,o)))setDirty();}
 public void forget(UUID id){mutable();if(observed.remove(id)!=null)setDirty();}
 private void mutable(){if(quarantined)throw new IllegalStateException("routine data quarantined");}
 @Override public CompoundTag save(CompoundTag root,HolderLookup.Provider lookup){root.putBoolean("Quarantined",quarantined);ListTag ps=new ListTag();places.forEach((c,p)->{CompoundTag n=new CompoundTag();n.putLong("Core",c);n.putUUID("Owner",p.owner);putPoint(n,"Food",p.food);putPoint(n,"Leisure",p.leisure);ps.add(n);});root.put("Points",ps);ListTag os=new ListTag();for(var o:observed.values()){CompoundTag n=new CompoundTag();n.putUUID("Npc",o.npc);n.putLong("Core",o.core);n.putUUID("Owner",o.owner);n.putString("Activity",o.phase.activity().name());n.putInt("Index",o.phase.index());n.putLong("Day",o.phase.day());n.putString("State",o.state.name());n.putString("Food",o.food.name());if(o.target!=null)n.putLong("Target",o.target);n.putInt("Requests",o.retry.requests());n.putLong("NextAt",o.retry.nextAt());n.putLong("ObservedAt",o.observedAt);os.add(n);}root.put("Observed",os);return root;}
 private static void putPoint(CompoundTag n,String key,Point p){if(p!=null){CompoundTag q=new CompoundTag();q.putLong("Pos",p.pos);q.putString("Block",p.block);n.put(key,q);}}
 private static Point readPoint(CompoundTag n,String key){if(!n.contains(key,Tag.TAG_COMPOUND))return null;var q=n.getCompound(key);if(!q.contains("Pos",Tag.TAG_LONG))throw new IllegalArgumentException("point");return new Point(q.getLong("Pos"),q.getString("Block"));}
 public static ResidentRoutineData load(CompoundTag root,HolderLookup.Provider lookup){var d=new ResidentRoutineData();boolean bad=root.getBoolean("Quarantined");var ps=root.getList("Points",Tag.TAG_COMPOUND);var os=root.getList("Observed",Tag.TAG_COMPOUND);if(ps.size()>SettlementRoster.MAX_TOWNS||os.size()>SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES)bad=true;
  for(int i=0;i<Math.min(ps.size(),SettlementRoster.MAX_TOWNS);i++)try{var n=ps.getCompound(i);if(!n.contains("Core",Tag.TAG_LONG))throw new IllegalArgumentException();long c=n.getLong("Core");UUID owner=n.getUUID("Owner");if(d.places.containsKey(c))throw new IllegalArgumentException();var food=readPoint(n,"Food");var leisure=readPoint(n,"Leisure");if(food!=null)d.point(c,owner,PointKind.FOOD,food);if(leisure!=null)d.point(c,owner,PointKind.LEISURE,leisure);}catch(RuntimeException e){bad=true;}
  for(int i=0;i<Math.min(os.size(),SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES);i++)try{var n=os.getCompound(i);var id=n.getUUID("Npc");if(d.observed.containsKey(id))throw new IllegalArgumentException();var phase=new ResidentRoutinePolicy.Phase(ResidentRoutinePolicy.Activity.valueOf(n.getString("Activity")),n.getInt("Index"),n.getLong("Day"));var retry=new ResidentRoutinePolicy.Retry(phase,n.getInt("Requests"),n.getLong("NextAt"));if(phase.index()<0||phase.index()>=16||retry.requests()>5)throw new IllegalArgumentException();d.observe(new Observation(id,n.getLong("Core"),n.getUUID("Owner"),phase,ResidentRoutinePolicy.State.valueOf(n.getString("State")),ResidentRoutinePolicy.Food.valueOf(n.getString("Food")),n.contains("Target",Tag.TAG_LONG)?n.getLong("Target"):null,retry,n.getLong("ObservedAt")));}catch(RuntimeException e){bad=true;}
  d.quarantined=bad;d.setDirty(false);return d;}
}
