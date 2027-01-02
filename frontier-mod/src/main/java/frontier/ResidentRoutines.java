package frontier;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;
import static frontier.ResidentRoutinePolicy.*;

/** Actual bounded navigation and observed availability; dairy orders own their cargo and effects. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class ResidentRoutines {
 private static final java.util.Map<String,Integer> CURSORS=new java.util.HashMap<>();
 private ResidentRoutines(){}
 public static void configure(SettlementService.Context c,ResidentRoutineData.PointKind kind,@Nullable BlockPos pos){
  var data=ResidentRoutineData.get(c.level());if(data.quarantined())throw new IllegalArgumentException("routine data quarantined");
  if(pos==null){data.point(c.town().core(),c.town().owner(),kind,null);return;}
  if(!c.level().hasChunkAt(pos)||c.level().getBlockState(pos).isAir())throw new IllegalArgumentException("loaded physical destination required");
  long key=pos.asLong();for(var town:c.roster().towns())if(town.core()==key||town.homes().contains(key)||java.util.Objects.equals(town.treasury(),key)||town.vacancies().stream().anyMatch(v->v.work()==key))throw new IllegalArgumentException("destination already reserved by settlement");
  if(kind==ResidentRoutineData.PointKind.FOOD){var chest=foodChest(c.level(),pos);if(chest==null||!chest.canOpen(c.actor()))throw new IllegalArgumentException("food requires accessible, initialized single unlocked chest");}
  if(adjacent(c.level(),pos)==null)throw new IllegalArgumentException("destination has no standable access cell");
  data.point(c.town().core(),c.town().owner(),kind,new ResidentRoutineData.Point(key,block(c.level(),pos)));
 }
 private static String block(ServerLevel level,BlockPos p){return BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString();}
 private static boolean sameBlock(ServerLevel level,BlockPos p,String expected){return level.hasChunkAt(p)&&block(level,p).equals(expected);}
 private static boolean standable(ServerLevel level,BlockPos p){return level.hasChunkAt(p)&&level.isInWorldBounds(p)&&level.getWorldBorder().isWithinBounds(p)&&level.getBlockState(p).getCollisionShape(level,p).isEmpty()&&level.getFluidState(p).isEmpty()&&level.getBlockState(p.above()).getCollisionShape(level,p.above()).isEmpty()&&level.getFluidState(p.above()).isEmpty()&&level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP);}
 static @Nullable BlockPos adjacent(ServerLevel level,BlockPos p){for(Direction d:Direction.Plane.HORIZONTAL){var q=p.relative(d);if(standable(level,q))return q;}return null;}
 private static @Nullable ChestBlockEntity foodChest(ServerLevel level,BlockPos pos){if(!level.hasChunkAt(pos)||!(level.getBlockState(pos).getBlock() instanceof ChestBlock)||level.getBlockState(pos).getValue(ChestBlock.TYPE)!=ChestType.SINGLE||!(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)||chest.getLootTable()!=null||chest.saveCustomOnly(level.registryAccess()).contains("Lock"))return null;return chest;}
 private static Food food(ServerLevel level,ResidentRoutineData.Point p){if(p==null)return Food.UNCONFIGURED;var pos=BlockPos.of(p.pos());if(!sameBlock(level,pos,p.block()))return Food.UNKNOWN;var chest=foodChest(level,pos);if(chest==null)return Food.UNKNOWN;for(int i=0;i<chest.getContainerSize();i++){var stack=chest.getItem(i);var id=BuiltInRegistries.ITEM.getKey(stack.getItem());if(!stack.isEmpty()&&"minecraft".equals(id.getNamespace())&&stack.has(DataComponents.FOOD))return Food.AVAILABLE;}return Food.EMPTY;}
 private record Destination(@Nullable BlockPos stand,@Nullable BlockPos focus,State failure){}
 private static Destination destination(ServerLevel level,FactoriaCoreBlockEntity core,SettlementRoster.Vacancy v,ResidentRoutineData.Places places,Phase phase,Food food){
  BlockPos focus;String expected=null;
  switch(phase.activity()){
   case REST->{focus=BlockPos.of(v.bed());if(!level.hasChunkAt(focus))return new Destination(null,null,State.UNLOADED);try{if(!SettlementService.bedHead(level,focus).equals(focus))return new Destination(null,null,State.NO_DESTINATION);}catch(IllegalArgumentException ex){return new Destination(null,null,State.NO_DESTINATION);}}
   case WORK->{focus=BlockPos.of(v.work());expected=v.workBlock();}
   case FOOD->{if(places.food()==null)return new Destination(null,null,State.NO_DESTINATION);focus=BlockPos.of(places.food().pos());expected=places.food().block();if(food==Food.EMPTY)return new Destination(null,null,State.NO_FOOD);if(food!=Food.AVAILABLE)return new Destination(null,null,State.NO_DESTINATION);}
   case LEISURE->{if(places.leisure()==null)return new Destination(null,null,State.NO_DESTINATION);focus=BlockPos.of(places.leisure().pos());expected=places.leisure().block();}
   case MARKET->{var z=core.marketZone();if(z==null)return new Destination(null,null,State.NO_DESTINATION);int x=(z.minX()+z.maxX())/2,y=z.y()+1,zz=(z.minZ()+z.maxZ())/2;for(var p:List.of(new BlockPos(x,y,zz),new BlockPos(z.minX(),y,z.minZ()),new BlockPos(z.maxX(),y,z.maxZ()),new BlockPos(z.minX(),y,z.maxZ()),new BlockPos(z.maxX(),y,z.minZ())))if(standable(level,p))return new Destination(p,p,State.UNREACHABLE);return new Destination(null,null,State.NO_DESTINATION);}
   default->throw new IllegalStateException();
  }
  if(!level.hasChunkAt(focus))return new Destination(null,null,State.UNLOADED);if(expected!=null&&!sameBlock(level,focus,expected))return new Destination(null,null,State.NO_DESTINATION);
  BlockPos stand=adjacent(level,focus);
  if(phase.activity()==Activity.REST && stand!=null && !HomeResidence.accessible(level,focus,stand))
   return new Destination(null,null,State.NO_DESTINATION);
  return new Destination(stand,focus,stand==null?State.NO_DESTINATION:State.UNREACHABLE);
 }
 private static boolean playerNearby(ServerLevel level,BlockPos core,int range){for(var player:level.players())if(!player.isSpectator()&&player.distanceToSqr(Vec3.atCenterOf(core))<=(double)range*range)return true;return false;}
 @SubscribeEvent public static void tick(LevelTickEvent.Post event){if(!(event.getLevel() instanceof ServerLevel level)||level.getGameTime()%20!=0)return;var roster=SettlementRoster.get(level);var data=ResidentRoutineData.get(level);if(roster.quarantined()||data.quarantined()||!EasyNpcBridge.availability().available())return;String key=level.dimension().location().toString();List<SettlementRoster.Entry> entries=new ArrayList<>();for(var town:roster.towns())for(var r:town.residents())entries.add(new SettlementRoster.Entry(town,r));if(level.getGameTime()%200==0)for(UUID id:data.observedIds())if(!roster.knownNpc(id))data.forget(id);if(entries.isEmpty())return;int cursor=Math.floorMod(CURSORS.getOrDefault(key,0),entries.size());for(int i=0;i<Math.min(4,entries.size());i++){var entry=entries.get((cursor+i)%entries.size());try{update(level,data,entry.town(),entry.resident());}catch(RuntimeException failure){org.slf4j.LoggerFactory.getLogger("frontier").warn("Resident routine held {}: {}",entry.resident().npc(),failure.toString());}}CURSORS.put(key,(cursor+Math.min(4,entries.size()))%entries.size());}
 @SubscribeEvent public static void unload(net.neoforged.neoforge.event.level.LevelEvent.Unload event){if(event.getLevel() instanceof ServerLevel level)CURSORS.remove(level.dimension().location().toString());}
 private static void update(ServerLevel level,ResidentRoutineData data,SettlementRoster.Town town,SettlementRoster.Resident resident){
  if (CourierJob.active(level,resident.npc()) || LandDevelopment.pending(level,resident.npc())
          || WarehouseVisit.pending(level,resident.npc()) || MunicipalLunch.pending(level,resident.npc())) return;
  var policy=ResidentRoutinePolicy.get();var phase=policy.phase(level.getDayTime());long now=level.getGameTime();var old=data.observation(resident.npc());if(old!=null&&(!old.owner().equals(town.owner())||old.core()!=town.core()))return;
  var retry=policy.retry(phase,old==null?null:old.retry(),now);var id=new VisitorIdentity(resident.npc(),town.owner(),level.dimension().location().toString(),BlockPos.of(town.core()));BlockPos corePos=id.core();var places=data.places(town.core(),town.owner());Food food=food(level,places.food());State state;Long target=null;
  if(resident.phase()!=SettlementRoster.Phase.HIRED)state=State.PAUSED;
  else if(!level.hasChunkAt(corePos))state=State.UNLOADED;
  else if(!(level.getBlockEntity(corePos) instanceof FactoriaCoreBlockEntity core)||!town.owner().equals(core.owner())||!core.isFormed())state=State.PAUSED;
  else if(!playerNearby(level,corePos,policy.playerRadius))state=State.NO_PLAYER;
  else if(town.vacancy(resident.vacancy())==null)state=State.NO_DESTINATION;
  else {
   var v=town.vacancy(resident.vacancy());
   if (phase.activity()==Activity.WORK && v.role().equals("husbandry")) DairyPens.dispatch(level,resident.npc());
   var dairy=phase.activity()==Activity.WORK&&v.role().equals("husbandry")?DairyJob.active(level,resident.npc()):null;
   var milk=phase.activity()==Activity.WORK&&v.role().equals("cheesemaker")?MilkRun.active(level,resident.npc()):null;
   var cellar=phase.activity()==Activity.WORK&&v.role().equals("cheesemaker")?CellarJob.active(level,resident.npc()):null;
   var cheese=phase.activity()==Activity.WORK&&v.role().equals("cheesemaker")?CheeseJob.active(level,resident.npc()):null;
   var service=phase.activity()==Activity.WORK && v.role().equals("cheesemaker") && cellar==null && milk==null && cheese==null
           ?CheeseService.routine(level,resident.npc()):null;
   var kitchen=(phase.activity()==Activity.WORK || phase.activity()==Activity.FOOD) && v.role().equals("cook")
           ?KitchenJob.active(level,resident.npc()):null;
   if (kitchen!=null && phase.activity()==Activity.FOOD && !kitchen.mealtime()) kitchen=null;
   var pizza=phase.activity()==Activity.WORK && v.role().equals("cook") && kitchen==null
           ?PizzaOrders.get(level).byCook(resident.npc()):null;
   var serviceFocus=service==null?null:service.target(level);
   if(service!=null && serviceFocus==null && !service.busy())service=null;
   Destination dest;
   if(dairy==null && kitchen==null && pizza==null && cheese==null && milk==null && cellar==null && service==null)dest=destination(level,core,v,places,phase,food);
   else {
    var focus=service!=null?serviceFocus:cellar!=null?cellar.target(level):milk!=null?milk.target(level):dairy!=null?dairy.target(level):cheese!=null?cheese.target(level):pizza!=null?pizza.target(level):kitchen.target(level);
    dest=focus==null?new Destination(null,null,State.PAUSED):new Destination(milk!=null?milk.stand(level,focus):adjacent(level,focus),focus,State.UNREACHABLE);
   }
   if(dest.stand==null)state=dest.failure;
   else {
    target=dest.stand.asLong();if(old!=null&&old.target()!=null&&!old.target().equals(target))EasyNpcBridge.stopRoutine(id,level,BlockPos.of(old.target()));
    // A moving escort target is a new leg. Failed requests for the same cell still use the normal retry budget.
    if((service!=null || milk!=null && (milk.phase==MilkRun.Phase.HAUL || milk.phase==MilkRun.Phase.BACK)) && old!=null && !target.equals(old.target()))
        retry=policy.retry(phase,null,now);
    var placement=cellar!=null && cellar.phase==CellarJob.Phase.PLACE?dest.focus:null;
    var motion=EasyNpcBridge.observeRoutine(id,level,dest.stand,
            kitchen!=null || pizza!=null || cheese!=null || milk!=null || cellar!=null || service!=null,placement);
    if(motion==EasyNpcBridge.RoutineMotion.ARRIVED){state=State.ARRIVED;EasyNpcBridge.lookAtRoutine(id,level,dest.focus);
     if(dairy!=null || kitchen!=null || pizza!=null || cheese!=null || milk!=null || cellar!=null || service!=null){
      boolean advanced=service!=null?service.arrive(level,dest.focus):cellar!=null?cellar.arrive(level,dest.focus):milk!=null?milk.arrive(level,dest.focus):dairy!=null?dairy.arrive(level,dest.focus):cheese!=null?cheese.arrive(level,dest.focus):pizza!=null?pizza.arrive(level,dest.focus):kitchen.arrive(level,dest.focus);
      if(advanced)retry=policy.retry(phase,null,now);
      else state=State.PAUSED;
     }
    }
    else if(motion==EasyNpcBridge.RoutineMotion.MOVING){
        if(retry.requests()>0&&now>=retry.nextAt()&&now-retry.nextAt()>=ResidentRoutinePolicy.TRAVEL_TIMEOUT_TICKS){EasyNpcBridge.stopRoutine(id,level,dest.stand);state=State.UNREACHABLE;}
        else state=State.MOVING;
    }
    else if(motion==EasyNpcBridge.RoutineMotion.MISSING||motion==EasyNpcBridge.RoutineMotion.UNAVAILABLE)state=State.UNKNOWN_ENTITY;
    else if(policy.mayRequest(retry,now)){
        retry=policy.requested(retry,now);
        boolean commute=phase.activity()==Activity.REST || phase.activity()==Activity.WORK && dairy==null && kitchen==null && pizza==null && cheese==null && milk==null && cellar==null && (service==null || !service.busy());
        boolean exit=commute && phase.activity()==Activity.WORK && v.role().equals("cheesemaker")
                && dest.focus.asLong()==v.work() && CellarPassage.leaving(level,
                new CheeseJob.Staff(town.id(),town.owner(),corePos,resident.npc(),v.id(),dest.focus));
        boolean cellarTrip=exit || cellar!=null && cellar.phase==CellarJob.Phase.PLACE || service!=null
                && (service.phase==CheeseService.Phase.CUT || service.phase==CheeseService.Phase.RETURN);
        var requested=EasyNpcBridge.requestRoutine(id,level,dest.stand,policy.maxRouteDistance,
                commute && !exit?BlockPos.of(v.bed()):null,cellarTrip);
        state=requested==EasyNpcBridge.RoutineMotion.MOVING?State.MOVING:requested==EasyNpcBridge.RoutineMotion.MISSING||requested==EasyNpcBridge.RoutineMotion.UNAVAILABLE?State.UNKNOWN_ENTITY:State.UNREACHABLE;
    }
    else state=State.UNREACHABLE;
   }
  }
  if(target==null){if(old!=null&&old.target()!=null)EasyNpcBridge.stopRoutine(id,level,BlockPos.of(old.target()));else EasyNpcBridge.deactivateRoutine(id,level);}
  data.observe(new ResidentRoutineData.Observation(resident.npc(),town.core(),town.owner(),phase,state,food,target,retry,now));
 }
 public static String status(SettlementService.Context c){var data=ResidentRoutineData.get(c.level());var places=data.places(c.town().core(),c.town().owner());StringBuilder s=new StringBuilder("Routine schedule: "+ResidentRoutinePolicy.get().phase(c.level().getDayTime()).activity()+"; food presence="+food(c.level(),places.food())+" (availability only, no consumption); leisure="+(places.leisure()==null?"unconfigured":BlockPos.of(places.leisure().pos()).toShortString()));for(var r:c.town().residents()){var o=data.observation(r.npc());s.append("\n").append(r.npc()).append(" ");if(o==null||!o.owner().equals(c.town().owner())||o.core()!=c.town().core())s.append("unobserved");else s.append(o.phase().activity()).append(" ").append(o.state()).append(" observed ").append(Math.max(0,c.level().getGameTime()-o.observedAt())).append(" ticks ago; attempts ").append(o.retry().requests());}return s.toString();}
}
