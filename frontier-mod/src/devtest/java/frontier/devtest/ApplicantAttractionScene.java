package frontier.devtest;
import frontier.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;
/** A funded free vacancy attracts exactly one real applicant while a player is near the owner's formed market; the user still hires. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class ApplicantAttractionScene {
 private static final String[] ROLES={"artisan","winemaker","husbandry"};
 private static final UUID[] VACANCY=new UUID[ROLES.length];
 private static BlockPos core;
 @SubscribeEvent public static void setup(FMLClientSetupEvent event){if(Scene.requested("frontier-applicant-attraction"))event.enqueueWork(()->Scene.launch(ApplicantAttractionScene::start));}
 private static void start(){Scene scene=new Scene("frontier-applicant-attraction").gui(false);
  boolean[] takenWhileFar={false,false},farStart={false,false},arrived={false},both={false};
  scene.server("hired resident and two funded free vacancies",c->{
   var be=FirstStepsTest.core(c.level());FirstStepsTest.verify(c.level(),be);be.setActiveNpcs(List.of());be.setOwnerOnPlacement(c.player());be.setTurnover(200);be.setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+24000);core=be.getBlockPos();
   for(BlockPos p:BlockPos.betweenClosed(core.offset(-8,-2,-7),core.offset(-4,1,7)))c.level().setBlock(p,p.getY()==core.getY()-2?Blocks.SMOOTH_STONE.defaultBlockState():Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
   BlockPos treasury=core.offset(-7,-1,5);c.level().setBlock(treasury,Blocks.CHEST.defaultBlockState(),Block.UPDATE_ALL);
   var coin=BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:cog"));if(coin==net.minecraft.world.item.Items.AIR)throw new IllegalStateException("missing cog");((ChestBlockEntity)c.level().getBlockEntity(treasury)).setItem(0,new ItemStack(coin,3));
   var state=SettlementService.context(c.player(),core,true);
   for(int i=0;i<ROLES.length;i++){BlockPos foot=core.offset(-7,-1,-5+4*i);var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);c.level().setBlock(foot,bed.setValue(BedBlock.PART,BedPart.FOOT),Block.UPDATE_CLIENTS);c.level().setBlock(foot.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),Block.UPDATE_CLIENTS);c.level().setBlock(core.offset(-4,-1,-5+4*i),Blocks.BARREL.defaultBlockState(),Block.UPDATE_ALL);SettlementService.registerHome(state,foot);}
   SettlementService.bindTreasury(state,treasury);
   for(int i=0;i<ROLES.length;i++)VACANCY[i]=SettlementService.vacancy(state,ROLES[i],core.offset(-6,-1,-5+4*i),core.offset(-4,-1,-5+4*i)).id();
   UUID hired=SettlementService.invite(state,VACANCY[0]);SettlementService.hire(state,hired);
   scene.check("owner hired one resident; two funded vacancies stay free",state.town().residents().size()==1&&state.town().vacancies().size()==3&&SettlementService.balance(state)==192&&inhabitant(c,1)==null&&inhabitant(c,2)==null);
  });
  scene.camera(0,5,0,80,90,25).ticks(20);
  scene.server("player beyond the attraction radius",c->{
   for(int i=1;i<ROLES.length;i++)farStart[i-1]=inhabitant(c,i)!=null;
   scene.check("no player within 64 blocks of the core",c.player().distanceToSqr(Vec3.atCenterOf(core))>64d*64d);
  });
  for(int i=0;i<7;i++){final int slice=i;scene.ticks(200);scene.server("watch without a nearby player "+slice,c->{for(int v=1;v<ROLES.length;v++)if(!farStart[v-1]&&inhabitant(c,v)!=null)takenWhileFar[v-1]=true;});}
  scene.server("attraction needs a nearby player",c->scene.check("funded free vacancies attract nobody while no player is near",!takenWhileFar[0]&&!takenWhileFar[1]));
  scene.server("invalidate one workplace and one bed before attraction",c->{
   c.level().setBlock(core.offset(-4,-1,-1),Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);
   c.level().setBlock(core.offset(-6,-1,3),Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
  });
  scene.camera(0,5,0,14,90,25).ticks(1400);
  scene.server("no applicant for missing anchors",c->{
   scene.check("unusable vacancies remain unoccupied",inhabitant(c,1)==null&&inhabitant(c,2)==null);
   c.level().setBlock(core.offset(-4,-1,-1),Blocks.BARREL.defaultBlockState(),Block.UPDATE_ALL);
   var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
   c.level().setBlock(core.offset(-7,-1,3),bed.setValue(BedBlock.PART,BedPart.FOOT),Block.UPDATE_CLIENTS);
   c.level().setBlock(core.offset(-6,-1,3),bed.setValue(BedBlock.PART,BedPart.HEAD),Block.UPDATE_CLIENTS);
  });
  for(int i=0;i<12;i++){final int slice=i;scene.ticks(200);scene.server("wait for the first applicant "+slice,c->{if(!arrived[0])for(int v=1;v<ROLES.length;v++)if(!farStart[v-1]&&inhabitant(c,v)!=null)arrived[0]=true;});}
  scene.ticks(100);
  scene.server("automatic applicant is one real marked Easy NPC",c->{
   var state=SettlementService.context(c.player(),core,false);var roster=state.roster();var town=state.town();int found=-1;
   for(int v=1;v<ROLES.length;v++)if(!farStart[v-1]&&roster.inhabitant(town,VACANCY[v])!=null)found=v;
   scene.check("a funded free vacancy attracted an applicant while the player is near",arrived[0]&&found>=0);
   if(found<0)return;final int slot=found;UUID applicant=roster.inhabitant(town,VACANCY[slot]).npc();
   var id=new VisitorIdentity(applicant,town.owner(),c.level().dimension().location().toString(),core);var handle=EasyNpcBridge.find(applicant,c.level()).handle();
   scene.check("automatic applicant is the marked Easy NPC of this settlement and waits for hire",handle!=null&&EasyNpcBridge.owned(id,c.level(),handle)&&town.resident(applicant).phase()==SettlementRoster.Phase.INVITED&&town.vacancy(VACANCY[found]).role().equals(ROLES[found]));
   scene.check("at most one candidate per vacancy",town.residents().stream().filter(r->r.vacancy().equals(VACANCY[slot])).count()==1);
   SettlementService.hire(state,applicant);
   scene.check("the user still hires the automatic applicant",town.resident(applicant).phase()==SettlementRoster.Phase.HIRED);
  });
  for(int i=0;i<12;i++){final int slice=i;scene.ticks(200);scene.server("wait for the second applicant "+slice,c->{if(!both[0])both[0]=inhabitant(c,1)!=null&&inhabitant(c,2)!=null;});}
  scene.ticks(300);
  scene.server("no duplicate candidates over time",c->{
   var state=SettlementService.context(c.player(),core,false);var town=state.town();var residents=town.residents();
   scene.check("three vacancies hold three distinct real residents",both[0]&&residents.size()==3&&residents.stream().map(SettlementRoster.Resident::npc).distinct().count()==3);
   boolean owned=residents.stream().allMatch(r->{var id=new VisitorIdentity(r.npc(),town.owner(),c.level().dimension().location().toString(),core);var handle=EasyNpcBridge.find(r.npc(),c.level()).handle();return handle!=null&&EasyNpcBridge.owned(id,c.level(),handle);});
   var group=c.level().getEntitiesOfClass(LivingEntity.class,new AABB(core).inflate(12,3,9));
   var humans=group.stream().filter(e->BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("easy_npc:humanoid"))
           .map(LivingEntity::getUUID).toList();
   scene.check("no legacy villager spawned in the new applicant scene",group.stream()
           .noneMatch(e->BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals("easy_npc:villager")));
   scene.check("every resident is one marked entity; no duplicate NPCs near the homes",owned&&humans.size()==3&&residents.stream().allMatch(r->humans.contains(r.npc())));
  });
  scene.camera(-5,3,-1,12,90,25).ticks(20).shot("automatic-applicant").ticks(60);scene.start();
 }
 private static SettlementRoster.Resident inhabitant(Scene.Ctx c,int index){var roster=SettlementRoster.get(c.level());var town=roster.town(core.asLong());return town==null?null:roster.inhabitant(town,VACANCY[index]);}
}
