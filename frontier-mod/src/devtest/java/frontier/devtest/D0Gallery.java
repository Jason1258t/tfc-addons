package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.VisitorIdentity;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT)
public final class D0Gallery {
    private static final int Y=78;
    private static final List<D0Site> sites=new ArrayList<>();
    private static final List<BlockPos> snow=new ArrayList<>();
    private static int frames;
    private static BlockState ridge;
    private static Mob npc;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-d0-gallery")) event.enqueueWork(() -> Scene.launch(D0Gallery::start));
    }

    private static void shot(Scene scene,String label,String view) {
        switch (view) {
            case "market" -> scene.camera(0,Y+4,0,29,157,22);
            case "yard" -> scene.camera(0,Y+4,0,30,-25,29);
            case "top" -> scene.camera(0,Y+3,0,31,180,90);
            case "counter" -> scene.camera(-10,Y+1.6,9,2.4,180,5);
            case "roof" -> scene.camera(-9,Y+4.4,7,9,145,30);
            default -> throw new IllegalArgumentException(view);
        }
        scene.synced(label,()->new BlockPos[]{scene.origin().offset(-12,Y,-10),scene.origin().offset(12,Y+11,10)});
        scene.client("кадры",()->frames=0).until("синхронизация "+label,300,()->frames>=6).shot(label);
    }

    private static void winter(Scene.Ctx c) {
        var site=sites.getFirst();
        int rejected=0;
        var layer=Blocks.SNOW.defaultBlockState();
        for (int x=0;x<=24;x++) for (int z=0;z<=20;z++) for (int y=10;y>=3;y--) {
            var base=site.p(x,y,z);
            if (c.level().isEmptyBlock(base)) continue;
            var pos=base.above();
            if (layer.canSurvive(c.level(),pos) && c.level().canSeeSky(pos)) {
                c.set(pos,layer); snow.add(pos);
            } else rejected++;
            break;
        }
        site.note("snow placed="+snow.size()+" rejected="+rejected);
        for (var point : new int[][]{{0,4,0},{3,5,3},{2,3,0},{14,4,9},{7,6,11},
                {7,8,0},{9,10,3},{17,9,2},{20,8,5}}) {
            var p=site.p(point);
            if (!c.level().isEmptyBlock(p)) site.note("snow "+Arrays.toString(point)+" base="
                    +c.level().getBlockState(p)+" above="+c.level().getBlockState(p.above()));
        }
    }

    private static void start() {
        var scene=new Scene("frontier-d0-gallery").gui(false);
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Post e)->{
            if (Minecraft.getInstance().screen==null) frames++;
        });
        scene.server("площадки B",c->{
            if (Scene.inWorld()) throw new IllegalStateException("Нужен новый мир");
            StandCalendar.set(c.level(),6000);
            c.level().setWeatherParameters(12000,0,false,false);
            c.player().removeAllEffects();
            for (int t=0;t<4;t++) {
                var mid=D0Project.rotate(12,0,10,t);
                sites.add(new D0Site(scene,c,t,c.at(-mid.x(),Y-t*15,-mid.z())));
            }
            // Forecourt is external to B. It gives the player a level approach.
            for (var p : BlockPos.betweenClosed(c.at(-17,Y,11),c.at(17,Y,19))) c.set(p.immutable(),Blocks.SMOOTH_STONE.defaultBlockState());
        });
        scene.client("FOV",()->scene.note("D0 FOV "+Minecraft.getInstance().options.fov().get()));
        scene.camera(0,Y+4,0,29,157,22);
        for (var stage : List.of("I","II","III")) {
            String name=stage.toLowerCase(Locale.ROOT);
            for (int i=0;i<4;i++) {
                int t=i;
                scene.server("пристройка "+stage+" "+t,c->sites.get(t).extend(stage));
            }
            scene.ticks(65);
            for (int i=0;i<4;i++) {
                int t=i;
                scene.server("сверка "+stage+" "+t,c->sites.get(t).snapshot("after",true));
                scene.server("контакты "+stage+" "+t,c->sites.get(t).inspect());
            }
            scene.ticks(25);
            for (var view : List.of("market","yard","top","counter","roof")) shot(scene,name+"-"+view,view);
            scene.server("слой снега",D0Gallery::winter).ticks(25);
            scene.server("снег после тиков",c->scene.check("D0 snow "+stage,!snow.isEmpty()
                    && snow.stream().allMatch(p->c.level().getBlockState(p).is(Blocks.SNOW))));
            shot(scene,name+"-snow","market");
            shot(scene,name+"-snow-roof","roof");
            scene.server("снятие снежного слоя",c->{
                for (var p : snow) if (c.level().getBlockState(p).is(Blocks.SNOW)) c.set(p,Blocks.AIR.defaultBlockState());
            }).ticks(30);
            scene.server("нет остатков",c->{
                scene.check("D0 thaw "+stage,snow.stream().allMatch(c.level()::isEmptyBlock));
                snow.clear();
                sites.getFirst().snapshot("thaw",false);
            });
            shot(scene,name+"-thaw","market");
        }
        scene.server("снять конёк",c->{
            var p=sites.getFirst().p(3,5,2);
            ridge=c.level().getBlockState(p);
            c.set(p,Blocks.AIR.defaultBlockState());
        }).ticks(45);
        shot(scene,"broken","roof");
        scene.server("ремонт конька",c->c.set(sites.getFirst().p(3,5,2),ridge)).ticks(45);
        shot(scene,"repaired","roof");
        scene.server("проверить ремонт",c->sites.getFirst().snapshot("repair",false));
        scene.server("маршрут Easy NPC",c->{
            var site=sites.getFirst();
            site.doors(true);
            var preset=ResourceLocation.parse("frontier:easy_npc/preset/guest_traveler.npc.snbt");
            var id=new VisitorIdentity(UUID.randomUUID(),c.player().getUUID(),c.level().dimension().location().toString(),site.p(2,1,1));
            var handle=EasyNpcBridge.spawn(preset,c.level(),Vec3.atBottomCenterOf(site.p(2,1,2)),id).orElseThrow();
            npc=(Mob)c.level().getEntity(handle.uuid());
            site.note("npc="+handle.uuid()+" initial="+npc.position());
        });
        for (var key : List.of("cash","stock","intake","bin11","files","desk")) {
            scene.server("путь "+key,c->{
                var site=sites.getFirst();
                var feet=site.p(D0Project.drawing("III").work().get(key).feet());
                var nav=npc.getNavigation();
                var path=nav.createPath(feet,0);
                site.note("route "+key+" pos="+npc.position()+" target="+feet+" canReach="+(path!=null && path.canReach())
                        +" nodes="+(path==null?0:path.getNodeCount())+" requested="+(path!=null && nav.moveTo(path,1.0)));
            }).ticks(145);
            scene.server("прибытие "+key,c->{
                var site=sites.getFirst();
                var feet=site.p(D0Project.drawing("III").work().get(key).feet());
                double distance=npc.position().distanceTo(Vec3.atBottomCenterOf(feet));
                site.note("arrival "+key+" pos="+npc.position()+" distance="+distance+" arrived="+(distance<1.0));
            });
        }
        scene.ticks(30).start();
    }
}
