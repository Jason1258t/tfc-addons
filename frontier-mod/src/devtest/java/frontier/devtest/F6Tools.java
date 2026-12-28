package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.F6Guide;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;

/** Disposable test only. Compare the installed implements without invoking plow() or harvest() directly. */
@EventBusSubscriber(modid="frontier_devtest")
public final class F6Tools {
    private static final String CROP="tfc:crop/cabbage", DIRT="tfc:dirt/mollisol", SOIL_ID="tfc:farmland/mollisol";
    private static final int Z=1588;
    private static final List<Lane> lanes=new ArrayList<>();
    private static String result;
    private static int elapsed, index, motion;
    private static F6Guide guide;
    private static Vec3 previousPos;
    private static final StringBuilder measurements=new StringBuilder();

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-f6-tools").requires(src -> src.hasPermission(2))
                .then(Commands.literal("start").executes(c -> {
                    if (result!=null || owner!=null) return 0;
                    result="RUNNING";
                    c.getSource().sendSuccess(()->Component.literal("FRONTIER F6 TOOLS START"),false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(c -> {
                    c.getSource().sendSuccess(()->Component.literal(result+" tick="+elapsed+" lanes="+index+measurements),false);
                    return 1;
                })));
    }

    private static void place(BlockPos p,String name) {
        level.setBlock(p,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(name)).orElseThrow().defaultBlockState(),3);
    }

    private record Lane(int x, boolean plow, boolean horse, Entity puller, Entity cart, Vec3 start) {
        static Lane create(int x,boolean plow,boolean horse) throws Exception {
            String name=plow?"plow":"reaper";
            var cart=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:"+name+"/maple"))
                    .orElseThrow().create(level);
            cart.setPos(x+.5,200,Z-1.5);
            require(level.addFreshEntity(cart),"add "+name);
            Entity puller;
            if (horse) {
                var h=(AbstractHorse)BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:horse"))
                        .orElseThrow().create(level);
                var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
                long now=(long)clock.getClass().getMethod("getTicks").invoke(clock);
                h.getClass().getMethod("setBirthTick",long.class).invoke(h,now-10000000L);
                h.getClass().getMethod("setFamiliarity",float.class).invoke(h,.5f);
                h.setNoAi(true); // the test advances this horse only while its guide is abreast
                h.setPos(x+.5,200,Z+.5);
                require(level.addFreshEntity(h),"add horse");
                puller=h;
            } else {
                puller=new FakePlayer(level,new GameProfile(new UUID(8,x),"ToolTest"+x));
                puller.setPos(x+.5,200,Z+.5);
                puller.setOnGround(true);
            }
            if (plow) {
                var tools=(Container)cart;
                for (int i=0;i<3;i++) {
                    tools.setItem(i,item("tfc:metal/hoe/copper"));
                    cart.getClass().getMethod("onContentsChanged",int.class).invoke(cart,i);
                }
                cart.getClass().getMethod("onInteractNotOpen",net.minecraft.world.entity.player.Player.class,InteractionHand.class)
                        .invoke(cart,owner,InteractionHand.MAIN_HAND);
                require((boolean)cart.getClass().getMethod("getPlowing").invoke(cart),"lower plow");
            }
            cart.getClass().getMethod("setPulling",Entity.class).invoke(cart,puller);
            for (int dx:new int[]{-2,-1,1,2}) for (int row=0;row<4;row++) {
                var soil=new BlockPos(x+dx,199,Z+row);
                place(soil,plow?DIRT:SOIL_ID);
                if (!plow) {
                    place(soil.above(),CROP);
                    if (row%2==0) mature(soil.above());
                }
            }
            return new Lane(x,plow,horse,puller,cart,cart.position());
        }

        boolean step() throws Exception {
            require(cart.getClass().getMethod("getPulling").invoke(cart)==puller,"detached "+x);
            if (puller.getZ()<Z+9.5) {
                if (!horse || guide.at(new BlockPos(x-3,200,puller.getBlockZ())))
                    puller.move(MoverType.SELF,new Vec3(0,0,.12));
                return false;
            }
            if (horse) guide.close();
            double dz=cart.getZ()-start.z;
            require(dz>7,"not moving "+x+" dz="+dz);
            int tilled=0, matureLeft=0, youngLeft=0, wear=0;
            for (int dx:new int[]{-2,-1,1,2}) for (int row=0;row<4;row++) {
                var p=new BlockPos(x+dx,199,Z+row);
                if (BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString().equals(SOIL_ID)) tilled++;
                if (BuiltInRegistries.BLOCK.getKey(level.getBlockState(p.above()).getBlock()).toString().equals(CROP)) {
                    if (row%2==0) matureLeft++; else youngLeft++;
                }
            }
            var box=new AABB(x-3,198,Z-2,x+4,203,Z+6);
            int food=0,seeds=0;
            for (var drop:level.getEntitiesOfClass(ItemEntity.class,box)) {
                if (drop.getItem().is(item(FOOD).getItem())) food+=drop.getItem().getCount();
                if (drop.getItem().is(item(SEED).getItem())) seeds+=drop.getItem().getCount();
            }
            if (plow) for (int i=0;i<3;i++) wear+=((Container) cart).getItem(i).getDamageValue();
            String label=(horse?" npcHorse":" fakePlayer")+(plow?"Plow":"Reaper");
            measurements.append(label).append(" dz=").append(Math.round(dz*100)/100.0)
                    .append(plow?" tilled="+tilled+" wear="+wear:
                            " matureLeft="+matureLeft+" youngLeft="+youngLeft+" food="+food+" seeds="+seeds);
            // Negative control. A horse with a walking NPC must not be reported as a successful machine harvest.
            if (horse) require(plow?tilled==0 && wear==0:matureLeft==8 && youngLeft==8 && food==0 && seeds==0,"horse effects "+label);
            cart.getClass().getMethod("setPulling",Entity.class).invoke(cart,new Object[]{null});
            return true;
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++elapsed==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (elapsed<90) return;
            if (elapsed==90) {
                start();
                for (var p:BlockPos.betweenClosed(new BlockPos(1600,198,1584),new BlockPos(1631,199,1599)))
                    level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
            }
            require(elapsed<1200,"timeout "+index);
            if (guide==null) {
                if (context().town().independent(farmer)==null) return;
                guide=new F6Guide(level,(Mob)level.getEntity(farmer),FARM);
                lanes.add(Lane.create(1604,true,true));
                lanes.add(Lane.create(1612,true,false));
                lanes.add(Lane.create(1620,false,true));
                lanes.add(Lane.create(1628,false,false));
                return;
            }
            var current=level.getEntity(farmer).position();
            if (previousPos!=null && previousPos.distanceToSqr(current)>.0001) motion++;
            previousPos=current;
            if (!lanes.get(index).step() || ++index<lanes.size()) return;
            require(motion>10,"missing NPC movement");
            result="FRONTIER F6 TOOLS MEASURED npcMotion="+motion;
        } catch (Throwable failure) {
            result="ASSERTFAIL F6 tools "+failure;
            failure.printStackTrace();
        }
        if (guide!=null) guide.close();
        level.players().remove(owner);
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        System.out.println(result+measurements);
    }
}
