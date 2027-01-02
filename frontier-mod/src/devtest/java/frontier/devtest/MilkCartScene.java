package frontier.devtest;

import frontier.MilkCart;
import frontier.MilkCartCargo;
import frontier.client.MilkCartRenderer;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import tfc.stand.scene.Scene;

/** The integrated server loads the rack. A spectator checks only the normal tracking payload on the client. */
@EventBusSubscriber(modid="frontier_devtest",value=Dist.CLIENT)
public final class MilkCartScene {
    private static final String NAME="frontier-milk-cart-ui18";
    private static final int START=1614,END=1625;
    private static final float YAW=-27,PITCH=24;
    private static UUID cart;
    private static int frames;

    @SubscribeEvent public static void setup(FMLClientSetupEvent e) {
        if (Scene.requested(NAME)) e.enqueueWork(()->Scene.launch(MilkCartScene::start));
    }

    private static Vec3 eye(int x) {
        return new Vec3(x+.5,201.15,1604.5).subtract(Vec3.directionFromRotation(PITCH,YAW).scale(4.7));
    }
    private static void camera(Scene scene,int x) {
        var eye=eye(x);
        scene.server("Ракурс у дороги",c->{
            c.player().setGameMode(GameType.SPECTATOR);
            c.player().teleportTo(c.level(),eye.x,eye.y-c.player().getEyeHeight(),eye.z,YAW,PITCH);
        });
        scene.until("Камера видит полосу",600,()->{
            var mc=Minecraft.getInstance();
            return mc.player.getEyePosition().distanceTo(eye)<.4 && mc.level.hasChunkAt(new BlockPos(x,200,1604));
        });
    }

    private static Entity visible(int x,int n) {
        var mc=Minecraft.getInstance();
        for (var entity:mc.level.entitiesForRendering()) {
            if (MilkCartCargo.supply(entity) && (cart==null || cart.equals(entity.getUUID()))
                    && MilkCartRenderer.count(entity)==n && entity.distanceToSqr(x+.5,200,1604.5)<1
                    && !entity.isRemoved() && !entity.isInvisibleTo(mc.player))
                return entity;
        }
        return null;
    }
    private static void shot(Scene scene,String label,int x,int n) {
        scene.until("Повозка на клиенте · бочек "+n,1500,()->visible(x,n)!=null);
        scene.client("Зафиксировать номер",()->{
            var current=visible(x,n);
            if (current!=null) cart=current.getUUID();
            scene.check("Кузов доступен для кадра "+label,current!=null);
            frames=0;
        });
        scene.server("Сверить груз на сервере",c->{
            var physical=MilkCartT18.cart();
            scene.check("Тот же номер и груз · "+n,physical!=null && physical.getUUID().equals(cart)
                    && MilkCart.barrelCount(physical)==n);
        });
        scene.until("Четыре кадра после ответа сервера",120,()->frames>=4 && visible(x,n)!=null);
        scene.shot(label);
    }
    private static void rendered(RenderFrameEvent.Post e) {
        if (Minecraft.getInstance().screen==null) frames++;
    }
    private static void start() {
        var scene=new Scene(NAME).gui(false);
        NeoForge.EVENT_BUS.addListener(MilkCartScene::rendered);
        camera(scene,START);
        scene.ticks(40).server("Подготовить настоящий рейс с тремя бочками",c->MilkCartT18.scene(c.level()));
        shot(scene,"01-Loaded",START,3);
        camera(scene,END);
        shot(scene,"02-Delivered",END,0);
        scene.start();
    }
}
