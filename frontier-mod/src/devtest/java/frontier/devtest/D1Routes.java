package frontier.devtest;

import frontier.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import tfc.stand.scene.Scene;

/** One authenticated walker. Measurements are server ticks, independent of client FPS. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT)
public final class D1Routes {
    private static D0Site site;
    private static Mob npc;
    private static VisitorIdentity id;
    private static Leg leg;
    private static volatile boolean finished;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-d1-routes")) event.enqueueWork(() -> {
            NeoForge.EVENT_BUS.addListener(D1Routes::tick);
            Scene.launch(D1Routes::start);
        });
    }

    private static BlockPos point(String key) {
        return key.equals("landing") ? site.p(10,1,5) : site.p(D0Project.drawing("III").work().get(key).feet());
    }
    private static void tick(ServerTickEvent.Post event) {
        if (leg != null && !finished) leg.sample();
    }

    private static final class Leg {
        final String key;
        final BlockPos start=npc.blockPosition(), target;
        final PostRoute route;
        final int wait;
        final boolean reject, obstruct;
        int ticks, exit, entry, consecutive, maxHold;
        double worst;
        BlockPos obstacle;
        final Set<BlockPos> visited=new LinkedHashSet<>();

        Leg(String name,boolean reject,boolean obstruct) {
            key=name;
            target=point(key);
            wait=key.equals("cash") ? 155 : 25;
            this.reject=reject;
            this.obstruct=obstruct;
            var nav=(GroundPathNavigation)npc.getNavigation();
            var vanilla=nav.createPath(target,0);
            site.note("D1 start "+key+" feet="+npc.position()+" onGround="+npc.onGround()
                    +" passDoors="+nav.canPassDoors()+" openMalus="+npc.getPathfindingMalus(PathType.DOOR_OPEN)
                    +" nativeEnd="+(vanilla==null?null:vanilla.getEndNode())+" reachable="+(vanilla!=null&&vanilla.canReach()));
            route=EasyNpcBridge.walkPost(id,site.level,target,500).orElseThrow();
        }
        void sample() {
            ticks++;
            var at=npc.blockPosition();
            visited.add(at);
            if (exit==0 && !at.equals(start)) exit=ticks;
            double distance=npc.position().distanceTo(Vec3.atBottomCenterOf(target));
            if (distance<.35 && npc.onGround() && at.equals(target)) {
                if (entry==0) entry=ticks;
                worst=Math.max(worst,distance);
                maxHold=Math.max(maxHold,++consecutive);
            } else consecutive=0;
            if (obstruct && obstacle==null && route.path().size()>3) {
                obstacle=route.path().get(3);
                if (!site.level.isEmptyBlock(obstacle)) throw new IllegalStateException("occupied");
                site.level.setBlockAndUpdate(obstacle,Blocks.STONE.defaultBlockState());
            }
            if (ticks%60==0) site.note("D1 trace "+key+" t="+ticks+" feet="+npc.position()+" state="+route.state()+" next="+route.path().stream().limit(2).toList());
            finished=consecutive>=wait || route.state()==PostRoute.State.BLOCKED || ticks>=440;
        }
        void verify() {
            site.note("D1 result "+key+" exit="+exit+" entry="+entry+" maxHold="+maxHold+" worst="+worst
                    +" state="+route.state()+" plans="+route.plans()+" final="+npc.position()+" via="+visited);
            boolean valid=reject ? route.state()==PostRoute.State.BLOCKED && entry==0 && exit==0
                : exit>0 && entry>=exit && consecutive>=wait && route.state()==PostRoute.State.WAITING;
            if (obstacle!=null) {
                valid &= !visited.contains(obstacle) && route.plans()>=2;
                site.level.removeBlock(obstacle,false);
            } else valid &= !obstruct;
            site.scene.check("D1 "+key+(reject?" refusal":" walk"),valid);
        }
    }

    private static void walk(Scene s,String key,boolean reject,boolean obstruct) {
        s.server("ход "+key,c->{
            finished=false;
            leg=new Leg(key,reject,obstruct);
        }).until("замер "+key,700,()->finished).server("итог "+key,c->{leg.verify();leg=null;});
    }
    private static void start() {
        var scene=new Scene("frontier-d1-routes").gui(false);
        scene.server("площадка",c->{
            if (Scene.inWorld()) throw new IllegalStateException("Нужен новый мир");
            StandCalendar.set(c.level(),6000);
            c.level().setWeatherParameters(12000,0,false,false);
            site=new D0Site(scene,c,0,c.at(-12,78,10));
            var book=site.p(2,1,1);
            var stack=new ItemStack(Frontier.CORE_ITEM.get());
            c.player().setYRot(180);
            c.player().setItemInHand(InteractionHand.MAIN_HAND,stack);
            var hit=new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false);
            scene.check("D1 route owner placement",Frontier.CORE_ITEM.get().place(
                    new BlockPlaceContext(c.player(),InteractionHand.MAIN_HAND,stack,hit)).consumesAction());
            site.prior.put(D0Project.rotate(2,1,1,0),c.level().getBlockState(book));
        }).camera(-6,81,3,14,-38,30);
        for (String stage : List.of("I","II","III")) {
            scene.server("пристройка "+stage,c->site.extend(stage)).ticks(65);
            scene.server("сверка "+stage,c->{
                site.snapshot("after",true);
                var core=(FactoriaCoreBlockEntity)c.level().getBlockEntity(site.p(2,1,1));
                scene.check("D1 route active "+stage,core.isActivePost() && c.player().getUUID().equals(core.owner()));
            });
        }
        scene.server("гость",c->{
            id=new VisitorIdentity(UUID.randomUUID(),c.player().getUUID(),c.level().dimension().location().toString(),site.p(2,1,1));
            var preset=ResourceLocation.parse(VisitorRules.presetId(VisitorRules.ROLE_GUEST));
            var handle=EasyNpcBridge.spawn(preset,c.level(),Vec3.atBottomCenterOf(point("clerk")),id).orElseThrow();
            npc=(Mob)c.level().getEntity(handle.uuid());
            site.note("D1 npc="+npc.getUUID()+" dimensions="+npc.getDimensions(npc.getPose())+" goals="+npc.goalSelector.getAvailableGoals().stream().map(g->g.getGoal().getClass().getSimpleName()).toList());
        });
        walk(scene,"intake",true,false);
        scene.server("открыть",c->site.doors(true));
        for (int pass=0;pass<2;pass++) {
            for (String key : List.of("cash","stock","intake","bin11","files","bin11","intake","stock","cash","clerk")) {
                walk(scene,key,false,false);
                if (pass==0 && key.equals("files")) scene.camera(-2.7,80.1,8,2.4,0,9).ticks(8).shot("files").camera(-6,81,3,14,-38,30);
                if (pass==0 && key.equals("clerk")) scene.camera(-10,79.6,9,2.4,180,5).shot("book");
            }
        }
        walk(scene,"intake",false,false);
        walk(scene,"bin11",false,true);
        walk(scene,"landing",false,false);
        scene.server("кабинет",c->{
            var nav=npc.getNavigation();
            var path=nav.createPath(point("desk"),0);
            for (int y=1;y<=5;y++) {
                var ladder=site.p(11,y,5);
                site.note("D1 ladder y="+y+" state="+site.level.getBlockState(ladder)+" clear="+site.clear(ladder));
            }
            site.note("D1 vertical from="+npc.position()+" onGround="+npc.onGround()+" target="+point("desk")
                +" end="+(path==null?null:path.getEndNode())+" nativeReach="+(path!=null&&path.canReach()));
            leg=null;
            npc.goalSelector.removeAllGoals(g->g instanceof PostRoute);
            site.note("D1 native request="+(path!=null && nav.moveTo(path,1)));
        }).ticks(145).server("высота",c->{
            site.note("D1 vertical final="+npc.position()+" distance="+npc.position().distanceTo(Vec3.atBottomCenterOf(point("desk"))));
            npc.discard();
        }).ticks(10).start();
    }
}
