package frontier.devtest;
import frontier.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;
import static frontier.ResidentRoutinePolicy.*;
/** Actual path and actual arrival between existing settlement anchors. No synthetic teleport for resident. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class ResidentRoutineAcceptanceScene {
 private static UUID npc;private static BlockPos work,food,leisure,bed;
 @SubscribeEvent public static void setup(FMLClientSetupEvent event){if(Scene.requested("frontier-routine-acceptance"))event.enqueueWork(()->Scene.launch(ResidentRoutineAcceptanceScene::start));}
 private static void start(){Scene scene=new Scene("frontier-routine-acceptance").gui(false);
  scene.server("actual hired NPC and valid physical anchors",c->{
   var core=FirstStepsTest.core(c.level());FirstStepsTest.verify(c.level(),core);core.setActiveNpcs(List.of());core.setOwnerOnPlacement(c.player());core.setTurnover(200);core.setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+24000);
   calendar(c.level(),6000);
   var pos=core.getBlockPos();for(BlockPos p:BlockPos.betweenClosed(pos.offset(-8,-2,-8),pos.offset(8,1,8))){if(Math.abs(p.getX()-pos.getX())<=1&&Math.abs(p.getZ()-pos.getZ())<=1)continue;c.level().setBlock(p,p.getY()==pos.getY()-2?Blocks.SMOOTH_STONE.defaultBlockState():Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);}
   var foot=pos.offset(-6,-1,-5);bed=foot.east();work=pos.offset(5,-1,-5);food=pos.offset(5,-1,5);leisure=pos.offset(-5,-1,5);var cash=pos.offset(-7,-1,5);
   var bs=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);c.level().setBlock(foot,bs.setValue(BedBlock.PART,BedPart.FOOT),Block.UPDATE_CLIENTS);c.level().setBlock(bed,bs.setValue(BedBlock.PART,BedPart.HEAD),Block.UPDATE_CLIENTS);
   c.level().setBlock(work,Blocks.BARREL.defaultBlockState(),Block.UPDATE_ALL);c.level().setBlock(food,Blocks.CHEST.defaultBlockState(),Block.UPDATE_ALL);c.level().setBlock(leisure,Blocks.OAK_PLANKS.defaultBlockState(),Block.UPDATE_ALL);c.level().setBlock(cash,Blocks.CHEST.defaultBlockState(),Block.UPDATE_ALL);
   var coins=BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:cog"));((ChestBlockEntity)c.level().getBlockEntity(cash)).setItem(0,new ItemStack(coins,1));var edible=new ItemStack(Items.BREAD,3);if(!edible.has(net.minecraft.core.component.DataComponents.FOOD))throw new IllegalStateException("test bread has no FOOD component");((ChestBlockEntity)c.level().getBlockEntity(food)).setItem(0,edible);
   var state=SettlementService.context(c.player(),pos,true);SettlementService.registerHome(state,bed);SettlementService.bindTreasury(state,cash);var v=SettlementService.vacancy(state,"artisan",bed,work);npc=SettlementService.invite(state,v.id());SettlementService.hire(state,npc);ResidentRoutines.configure(state,ResidentRoutineData.PointKind.FOOD,food);ResidentRoutines.configure(state,ResidentRoutineData.PointKind.LEISURE,leisure);
   scene.check("real applicant hired and physical routine points configured",true);
   var wrong=new VisitorIdentity(npc,UUID.randomUUID(),c.level().dimension().location().toString(),core.getBlockPos());
   scene.check("wrong owner marker cannot order movement",EasyNpcBridge.requestRoutine(wrong,c.level(),work.north(),64)==EasyNpcBridge.RoutineMotion.MISSING);
  });
  scene.ticks(360);
  scene.server("food arrival and real stock unchanged",c->{var core=FirstStepsTest.core(c.level());arrived(scene,c.level(),core,Activity.FOOD,food);var o=ResidentRoutineData.get(c.level()).observation(npc);scene.check("food availability observed, not consumed",o.food()==Food.AVAILABLE&&((ChestBlockEntity)c.level().getBlockEntity(food)).getItem(0).getCount()==3);((ChestBlockEntity)c.level().getBlockEntity(food)).setItem(0,ItemStack.EMPTY);});
  scene.ticks(40);
  scene.server("empty food and blocked real route",c->{var o=ResidentRoutineData.get(c.level()).observation(npc);scene.check("empty food observable",o.food()==Food.EMPTY&&o.state()==State.NO_FOOD);
   for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)if(Math.abs(x)==2||Math.abs(z)==2)for(int y=0;y<3;y++)c.level().setBlock(work.offset(x,y,z),Blocks.SMOOTH_STONE.defaultBlockState(),Block.UPDATE_ALL);
   calendar(c.level(),7500);});
  scene.ticks(340);
  scene.server("bounded failed path and market phase",c->{var o=ResidentRoutineData.get(c.level()).observation(npc);scene.check("route to enclosed workplace rejects with bounded retries",o.phase().activity()==Activity.WORK&&o.state()==State.UNREACHABLE&&o.retry().requests()<=3&&o.retry().requests()>0);
   for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)if(Math.abs(x)==2||Math.abs(z)==2)for(int y=0;y<3;y++)c.level().setBlock(work.offset(x,y,z),Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);
   calendar(c.level(),9700);});
  scene.ticks(360);
  scene.server("real market arrival",c->{var core=FirstStepsTest.core(c.level());var o=ResidentRoutineData.get(c.level()).observation(npc);var p=o.target()==null?core.getBlockPos():BlockPos.of(o.target());var z=core.marketZone();scene.check("actual resident at valid market square",o.target()!=null&&o.phase().activity()==Activity.MARKET&&o.state()==State.ARRIVED&&p.getX()>=z.minX()&&p.getX()<=z.maxX()&&p.getZ()>=z.minZ()&&p.getZ()<=z.maxZ()&&actualPosition(c.level(),core).distanceToSqr(Vec3.atBottomCenterOf(p))<=2.25);calendar(c.level(),10600);});
  scene.ticks(360);
  scene.server("leisure arrival and removal",c->{var core=FirstStepsTest.core(c.level());arrived(scene,c.level(),core,Activity.LEISURE,leisure);c.level().setBlock(leisure,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);});
  scene.ticks(40);
  scene.server("missing destination holds, night return",c->{var o=ResidentRoutineData.get(c.level()).observation(npc);scene.check("removed destination not claimed reached",o.state()==State.NO_DESTINATION);scene.check("custom route objective removed on missing destination",!hasRouteObjective(c.level()));calendar(c.level(),13000);});
  scene.ticks(360);
  scene.server("actual home and persisted observed routine",c->{var core=FirstStepsTest.core(c.level());arrived(scene,c.level(),core,Activity.REST,bed);scene.check("custom route objective removed on arrival",!hasRouteObjective(c.level()));var data=ResidentRoutineData.get(c.level());var saved=data.save(new CompoundTag(),c.level().registryAccess());var loaded=ResidentRoutineData.load(saved,c.level().registryAccess());scene.check("actual route observation saved and restored",!loaded.quarantined()&&loaded.observation(npc).equals(data.observation(npc)));});
  scene.camera(0,7,0,9,180,55).ticks(20).shot("resident-night-return").ticks(60);scene.start();
 }
 /** The isolated copy uses TFC's actual calendar owner, not vanilla dayTime (overwritten every tick). */
 private static void calendar(net.minecraft.server.level.ServerLevel level,int desired){try{
  if(level!=level.getServer().overworld())throw new IllegalStateException("calendar fixture requires isolated overworld");
  Class<?> calendars=Class.forName("net.dries007.tfc.util.calendar.Calendars");Object server=calendars.getField("SERVER").get(null);Class<?> type=server.getClass();
  type.getMethod("setCalendarTickRate",float.class).invoke(server,0f);
  long current=(Long)type.getMethod("getCalendarTicks").invoke(server);long delta=Math.floorMod(desired-Math.floorMod(current+18000L,24000L),24000L);
  type.getMethod("skipForwardBy",long.class).invoke(server,delta);
  if(Math.floorMod(level.getDayTime(),24000L)!=desired)throw new IllegalStateException("actual calendar phase failed: "+level.getDayTime());
  System.out.println("FRONTIER ROUTINE fixture actual TFC calendar dayTime="+level.getDayTime()+" desired="+desired);
 }catch(ReflectiveOperationException e){throw new IllegalStateException("exact TFC calendar fixture API unavailable",e);}}
 private static boolean hasRouteObjective(net.minecraft.server.level.ServerLevel level){try {var handle=EasyNpcBridge.find(npc,level).handle();if(handle==null)throw new IllegalStateException("missing resident");String p="de.markusbordihn.easynpc.";Class<?> easy=Class.forName(p+"entity.easynpc.EasyNPC"),cap=Class.forName(p+"entity.easynpc.data.ObjectiveDataCapable"),setClass=Class.forName(p+"data.objective.ObjectiveDataSet"),entry=Class.forName(p+"data.objective.ObjectiveDataEntry");Object obj=easy.getMethod("getEasyNPCObjectiveData").invoke(handle.raw());Object set=cap.getMethod("getObjectiveDataSet").invoke(obj);for(Object e:(java.util.Set<?>)setClass.getMethod("getObjectives").invoke(set))if(ResourceLocation.parse("frontier:resident_route").equals(entry.getMethod("getCustomObjectiveId").invoke(e)))return true;return false;}catch(ReflectiveOperationException e){throw new IllegalStateException(e);}}
 private static Vec3 actualPosition(net.minecraft.server.level.ServerLevel level,FactoriaCoreBlockEntity core){var handle=EasyNpcBridge.find(npc,level).handle();var id=new VisitorIdentity(npc,core.owner(),level.dimension().location().toString(),core.getBlockPos());if(handle==null||!EasyNpcBridge.owned(id,level,handle)||!(handle.raw() instanceof net.minecraft.world.entity.Entity entity))throw new IllegalStateException("not actual owned NPC");return entity.position();}
 private static void arrived(Scene scene,net.minecraft.server.level.ServerLevel level,FactoriaCoreBlockEntity core,Activity activity,BlockPos expected){var o=ResidentRoutineData.get(level).observation(npc);Vec3 pos=actualPosition(level,core);boolean success=false;if(o!=null&&o.target()!=null){var target=BlockPos.of(o.target());success=o.phase().activity()==activity&&o.state()==State.ARRIVED&&pos.distanceToSqr(Vec3.atBottomCenterOf(target))<=2.25&&target.distManhattan(expected)==1;}
 System.out.println("FRONTIER ROUTINE actual "+activity+" pos="+pos+" observation="+o);scene.check("real position at "+activity,success);}
}
