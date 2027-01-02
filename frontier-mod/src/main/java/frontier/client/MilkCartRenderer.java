package frontier.client;

import com.mojang.math.Axis;
import frontier.Frontier;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID,value=Dist.CLIENT)
public final class MilkCartRenderer {
    private static final Map<Entity,Integer> loads=new IdentityHashMap<>();
    private static final ResourceLocation OAK=ResourceLocation.fromNamespaceAndPath("tfc","wood/barrel/oak");
    private static BlockState barrel;

    public static int count(Entity cart) {return loads.getOrDefault(cart,0);}
    public static void update(Entity cart,int count) {
        if (count==0) loads.remove(cart);
        else loads.put(cart,count);
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
        if (e.getLevel().isClientSide()) loads.remove(e.getEntity());
    }
    @SubscribeEvent public static void disconnect(ClientPlayerNetworkEvent.LoggingOut e) {loads.clear();}

    private static BlockState sealed() {
        var state=BuiltInRegistries.BLOCK.get(OAK).defaultBlockState();
        for (var p:state.getProperties()) {
            if (p instanceof BooleanProperty b && b.getName().equals("sealed")) state=state.setValue(b,true);
            if (p instanceof DirectionProperty d && d.getName().equals("facing") && d.getPossibleValues().contains(Direction.UP))
                state=state.setValue(d,Direction.UP);
        }
        return state;
    }

    // Astikor 1.2.4 uses the vector to the pulling horse instead of entity yaw when harnessed.
    private record Angles(float yaw,float pitch) {
        private static Method info,yawMethod,pitchMethod;
        private static boolean unsupported;
        static Angles of(Entity cart,float dt) {
            if (!unsupported) try {
                if (info==null) {
                    info=cart.getClass().getMethod("getInfo",float.class);
                    yawMethod=info.getReturnType().getMethod("getYaw");
                    pitchMethod=info.getReturnType().getMethod("getPitch");
                }
                var rotation=info.invoke(cart,dt);
                float y=(float)yawMethod.invoke(rotation);
                float x=(float)pitchMethod.invoke(rotation);
                if (Float.isFinite(y) && Float.isFinite(x)) return new Angles(y,x);
            } catch (ReflectiveOperationException | ClassCastException badApi) {
                unsupported=true;
            }
            return new Angles(Mth.rotLerp(dt,cart.yRotO,cart.getYRot()),Mth.lerp(dt,cart.xRotO,cart.getXRot()));
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent e) {
        if (e.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || loads.isEmpty()) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        if (barrel==null) barrel=sealed();
        if (barrel.isAir()) return;
        var camera=e.getCamera().getPosition();
        var dispatcher=mc.getEntityRenderDispatcher();
        var stack=e.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        for (var entry:loads.entrySet()) {
            var cart=entry.getKey();
            if (cart.level()!=mc.level || cart.isRemoved() || cart.isInvisibleTo(mc.player)
                    || !dispatcher.shouldRender(cart,e.getFrustum(),camera.x,camera.y,camera.z)) continue;
            float dt=e.getPartialTick().getGameTimeDeltaPartialTick(!mc.level.tickRateManager().isEntityFrozen(cart));
            var angles=Angles.of(cart,dt);
            int light=dispatcher.getPackedLightCoords(cart,dt);
            stack.pushPose();
            try {
                stack.translate(Mth.lerp(dt,cart.xOld,cart.getX())-camera.x,Mth.lerp(dt,cart.yOld,cart.getY())-camera.y,
                        Mth.lerp(dt,cart.zOld,cart.getZ())-camera.z);
                stack.mulPose(Axis.YP.rotationDegrees(180-angles.yaw));
                stack.translate(0,MilkRackLayout.AXLE,1d/16);
                stack.mulPose(Axis.XN.rotationDegrees(angles.pitch));
                for (var seat:MilkRackLayout.forCount(entry.getValue())) {
                    stack.pushPose();
                    try {
                        stack.translate(seat.x()/16,2d/16,seat.z()/16);
                        stack.scale(MilkRackLayout.SCALE,MilkRackLayout.SCALE,MilkRackLayout.SCALE);
                        stack.translate(-.5,0,-.5);
                        mc.getBlockRenderer().renderSingleBlock(barrel,stack,buffers,light,OverlayTexture.NO_OVERLAY,ModelData.EMPTY,null);
                    } finally {stack.popPose();}
                }
            } finally {stack.popPose();}
        }
    }
}
