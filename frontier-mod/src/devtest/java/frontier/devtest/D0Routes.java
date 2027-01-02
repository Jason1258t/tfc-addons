package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.VisitorIdentity;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import tfc.stand.scene.Scene;

/** Independent starts. A failed exit from the shop must not preclude measuring the ladder. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT)
public final class D0Routes {
    private static D0Site site;
    private static Mob npc;

    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        if (Scene.requested("frontier-d0-routes")) event.enqueueWork(() -> Scene.launch(D0Routes::start));
    }

    private static void route(Scene scene,int x,int y,int z,String key) {
        scene.server("старт "+key,c->{
            var feet=site.p(x,y,z);
            if (!site.clear(feet)) throw new IllegalStateException("Нет старта "+feet);
            var preset=ResourceLocation.parse("frontier:easy_npc/preset/guest_traveler.npc.snbt");
            var id=new VisitorIdentity(UUID.randomUUID(),c.player().getUUID(),c.level().dimension().location().toString(),site.p(2,1,1));
            var handle=EasyNpcBridge.spawn(preset,c.level(),Vec3.atBottomCenterOf(feet),id).orElseThrow();
            npc=(Mob)c.level().getEntity(handle.uuid());
        }).ticks(5);
        var target=key.equals("landing") ? new int[]{10,1,5} : D0Project.drawing("III").work().get(key).feet();
        String label=x+","+y+","+z+" -> "+key;
        scene.server("путь "+label,c->{
            var nav=npc.getNavigation();
            var path=nav.createPath(site.p(target),0);
            site.note("route "+label+" start="+npc.position()+" target="+site.p(target)
                    +" canReach="+(path!=null && path.canReach())+" end="+(path==null ? null : path.getEndNode())
                    +" requested="+(path!=null && nav.moveTo(path,1.0)));
        }).ticks(145);
        scene.server("прибытие "+label,c->{
            double distance=npc.position().distanceTo(Vec3.atBottomCenterOf(site.p(target)));
            site.note("arrival "+label+" pos="+npc.position()+" distance="+distance+" arrived="+(distance<1.0));
            npc.discard();
        });
    }

    private static void start() {
        var scene=new Scene("frontier-d0-routes").gui(false);
        scene.server("площадка",c->{
            if (Scene.inWorld()) throw new IllegalStateException("Нужен новый мир");
            StandCalendar.set(c.level(),6000);
            c.level().setWeatherParameters(12000,0,false,false);
            site=new D0Site(scene,c,0,c.at(-12,78,10));
        });
        scene.camera(-6,81,3,14,-38,30);
        for (String stage : List.of("I","II","III")) {
            scene.server("пристройка "+stage,c->site.extend(stage)).ticks(65);
            scene.server("сверка "+stage,c->site.snapshot("after",true));
        }
        scene.server("открыть",c->site.doors(true)).ticks(30).shot("yard");
        route(scene,5,1,6,"intake");
        route(scene,6,1,9,"bin11");
        route(scene,11,1,12,"transfer");
        route(scene,8,1,7,"files");
        route(scene,9,1,5,"files");
        route(scene,9,1,2,"landing");
        route(scene,10,1,5,"desk");
        route(scene,19,1,5,"dock5");
        scene.ticks(20).start();
    }
}
