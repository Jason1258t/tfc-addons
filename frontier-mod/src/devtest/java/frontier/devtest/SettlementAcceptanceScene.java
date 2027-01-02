package frontier.devtest;
import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import tfc.stand.scene.Scene;

/** Real settlement commands service, actual blocks and Easy NPC applicant. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
public final class SettlementAcceptanceScene {
    private static UUID vacancy,npc; private static BlockPos firstBed,secondBed,treasury;
    private static boolean prepared;
    private static int presentFrames, absentFrames;
    private static final long TRADER_AT = 144000, GUEST_AT = 108000;

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-settlement-acceptance")) event.enqueueWork(() -> {
            NeoForge.EVENT_BUS.addListener(SettlementAcceptanceScene::beforeTicks);
            NeoForge.EVENT_BUS.addListener(SettlementAcceptanceScene::rendered);
            Scene.launch(SettlementAcceptanceScene::start);
        });
    }

    private static void beforeTicks(ServerStartedEvent event) {
        if (!Scene.inWorld() || event.getServer().isDedicatedServer()) return;
        var level = event.getServer().overworld();
        var core = FirstStepsTest.core(level);
        // Verify the exact restart snapshot first. On a slow client the 12000 tick guest
        // appointment can expire while the loading screen is still visible.
        FirstStepsTest.verify(level, core);
        System.out.println("FRONTIER SETTLEMENT restart snapshot verified at tick " + level.getGameTime());
        core.setSchedule(TRADER_AT, GUEST_AT);
        prepared = true;
    }

    private static void rendered(RenderFrameEvent.Post event) {
        var level = Minecraft.getInstance().level;
        if (level == null || npc == null) return;
        for (var entity : level.entitiesForRendering()) {
            if (npc.equals(entity.getUUID())) {
                presentFrames++;
                absentFrames = 0;
                return;
            }
        }
        absentFrames++;
        presentFrames = 0;
    }

    private static void start(){Scene scene=new Scene("frontier-settlement-acceptance").gui(false);
        scene.server("actual housing, authority, funds and vacancy",c->{
            if (!prepared) throw new IllegalStateException("restart snapshot not checked");
            var core=FirstStepsTest.core(c.level());
            FirstStepsTest.verify(c.level(),core,TRADER_AT,GUEST_AT);
            StandCalendar.set(c.level(),6000);
            c.player().removeAllEffects();
            core.setActiveNpcs(List.of());core.setOwnerOnPlacement(c.player());
            scene.check("progression rejects before 200 completed deals",rejected(()->SettlementService.context(c.player(),core.getBlockPos(),true)));
            core.setTurnover(200);core.setSchedule(c.level().getGameTime()+48000,c.level().getGameTime()+24000);
            var stranger=FakePlayerFactory.get(c.level(),new GameProfile(UUID.randomUUID(),"SettlementOther"));stranger.setPos(c.player().position());
            scene.check("unauthorized player denied",rejected(()->SettlementService.context(stranger,core.getBlockPos(),true)));
            var context=SettlementService.context(c.player(),core.getBlockPos(),true);
            BlockPos foot=core.getBlockPos().offset(-7,-1,-5),foot2=core.getBlockPos().offset(-7,-1,3),work=core.getBlockPos().offset(-5,-1,5),work2=core.getBlockPos().offset(-6,-1,5);
            treasury=core.getBlockPos().offset(-7,-1,5);firstBed=foot.east();secondBed=foot2.east();
            for(BlockPos p:BlockPos.betweenClosed(core.getBlockPos().offset(-8,-2,-6),core.getBlockPos().offset(-4,1,6)))c.level().setBlock(p,p.getY()==core.getBlockPos().getY()-2?Blocks.SMOOTH_STONE.defaultBlockState():Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
            placeBed(c.level(),foot);placeBed(c.level(),foot2);c.level().setBlock(work,Blocks.BARREL.defaultBlockState(),Block.UPDATE_ALL);c.level().setBlock(work2,Blocks.CRAFTING_TABLE.defaultBlockState(),Block.UPDATE_ALL);c.level().setBlock(treasury,Blocks.CHEST.defaultBlockState(),Block.UPDATE_ALL);
            SettlementService.registerHome(context,foot);SettlementService.registerHome(context,firstBed);SettlementService.registerHome(context,secondBed);
            scene.check("bed head and foot are one place, two actual homes",context.town().homes().size()==2);
            scene.check("non-bed registration rejected",rejected(()->SettlementService.registerHome(context,work)));
            SettlementService.bindTreasury(context,treasury);
            scene.check("empty treasury rejects actual vacancy",rejected(()->SettlementService.vacancy(context,"artisan",firstBed,work)));
            var chest=(ChestBlockEntity)c.level().getBlockEntity(treasury);var coin=BuiltInRegistries.ITEM.get(ResourceLocation.parse("numismatics:cog"));if(coin==Items.AIR)throw new IllegalStateException("missing cog");chest.setItem(0,new ItemStack(coin,1));
            var v=SettlementService.vacancy(context,"artisan",firstBed,work);vacancy=v.id();
            scene.check("actual physical funds gate reserves one vacancy",SettlementService.balance(context)==64&&context.town().vacancies().size()==1);
            scene.check("same bed cannot reserve second role",rejected(()->SettlementService.vacancy(context,"artisan",firstBed,work2)));
            scene.check("same funds cannot reserve two vacancies",rejected(()->SettlementService.vacancy(context,"artisan",secondBed,work2)));
            npc=SettlementService.invite(context,vacancy);
            var identity=new VisitorIdentity(npc,core.owner(),c.level().dimension().location().toString(),core.getBlockPos());var handle=EasyNpcBridge.find(npc,c.level()).handle();
            scene.check("actual marked applicant exists",handle!=null&&EasyNpcBridge.owned(identity,c.level(),handle));
            scene.check("duplicate invitation rejected",rejected(()->SettlementService.invite(context,vacancy)));
            SettlementService.hire(context,npc);
            scene.check("same real UUID becomes hired",context.town().resident(npc).phase()==SettlementRoster.Phase.HIRED);
            scene.check("duplicate hire/wrong home rejected",rejected(()->SettlementService.hire(context,npc))&&rejected(()->SettlementService.move(context,vacancy,work)));
            scene.check("no fake payroll or mint",chest.getItem(0).getCount()==1&&SettlementService.balance(context)==64);
            c.level().setBlock(firstBed,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL);
        });
        scene.camera(-6,5,-5,4,165,18).ticks(80);
        scene.server("broken bed grace, move and save/load",c->{
            var core=FirstStepsTest.core(c.level());var state=SettlementService.context(c.player(),core.getBlockPos(),false);
            var before=state.town().resident(npc);scene.check("broken home is recorded during grace, not deleted",before!=null&&before.missingSince()>=0&&before.phase()==SettlementRoster.Phase.HIRED);
            SettlementService.move(state,vacancy,secondBed);
            scene.check("same resident moved to free actual bed",state.town().vacancy(vacancy).bed()==secondBed.asLong()&&state.town().resident(npc).missingSince()==-1);
            var saved=state.roster().save(new CompoundTag(),c.level().registryAccess());var loaded=SettlementRoster.load(saved,c.level().registryAccess());var copy=loaded.town(core.getBlockPos().asLong());
            scene.check("actual roster NBT preserves bed, vacancy, owner and NPC",!loaded.quarantined()&&copy.owner().equals(core.owner())&&copy.vacancy(vacancy).bed()==secondBed.asLong()&&copy.resident(npc).phase()==SettlementRoster.Phase.HIRED);
            scene.check("physical chest unchanged after hire/move",SettlementService.balance(state)==64);
        });
        scene.client("начать отсчёт кадров жителя", () -> presentFrames = 0);
        scene.until("тот же UUID у клиента после найма", 600, () -> presentFrames >= 4);
        scene.shot("actual-hired-resident");
        scene.server("confirmed dismissal and release",c->{var core=FirstStepsTest.core(c.level());var state=SettlementService.context(c.player(),core.getBlockPos(),false);
            if(!SettlementService.dismiss(state,npc))throw new IllegalStateException("departure not yet confirmed");
            scene.check("tombstone confirmed and resident released",state.town().residents().isEmpty()&&EasyNpcBridge.find(npc,c.level()).handle()==null);
            state.roster().closeVacancy(state.town(),vacancy);SettlementService.removeHome(state,firstBed);SettlementService.removeHome(state,secondBed);
            scene.check("vacancy and both housing claims released; no coin change",state.town().vacancies().isEmpty()&&state.town().homes().isEmpty()&&SettlementService.balance(state)==64);
        });
        scene.client("начать отсчёт после увольнения", () -> absentFrames = 0);
        scene.until("житель убран у клиента", 600, () -> absentFrames >= 4);
        scene.shot("settlement-released").ticks(60);scene.start();
    }
    private static void placeBed(net.minecraft.server.level.ServerLevel level,BlockPos foot){var state=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);level.setBlock(foot,state.setValue(BedBlock.PART,BedPart.FOOT),Block.UPDATE_CLIENTS);level.setBlock(foot.east(),state.setValue(BedBlock.PART,BedPart.HEAD),Block.UPDATE_CLIENTS);}
    private static boolean rejected(Runnable action){try{action.run();return false;}catch(IllegalArgumentException|IllegalStateException expected){return true;}}
}
