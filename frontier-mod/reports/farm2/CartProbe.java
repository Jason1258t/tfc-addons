package frontier.devtest;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Probes only installed carts. Scripted horse movement; no Frontier AI, player driver or mod patches. */
@EventBusSubscriber(modid="frontier_devtest")
public final class CartProbe {
    private static int ticks;
    private static final String[] types={"supply_cart","seed_drill","plow","reaper"};
    private record Lane(String name,AbstractHorse horse,Entity cart,Vec3 start,int x) {}
    private static final List<Lane> lanes=new ArrayList<>();
    private static final String seed="tfc:seeds/cabbage", crop="tfc:crop/cabbage";
    private static void trace(String line) {System.out.println("FarmII "+line);}
    private static ResourceLocation id(String key) {return ResourceLocation.parse(key);}
    private static ItemStack item(String key) {return new ItemStack(BuiltInRegistries.ITEM.getOptional(id(key)).orElseThrow());}
    private static void setup(ServerLevel level) throws Exception {
        StandCalendar.set(level,3000);
        var soil=BuiltInRegistries.BLOCK.getOptional(id("tfc:farmland/mollisol")).orElseThrow();
        var cropBlock=BuiltInRegistries.BLOCK.getOptional(id(crop)).orElseThrow();
        for (var p:BlockPos.betweenClosed(new BlockPos(1600,198,1600),new BlockPos(1631,199,1615)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        long now=(long)clock.getClass().getMethod("getTicks").invoke(clock);
        var keys=BuiltInRegistries.ENTITY_TYPE.keySet().stream().filter(k->k.getNamespace().equals("tfcastikorcarts")
                && k.getPath().contains("maple")).toList();
        trace("registry "+keys);
        for (int i=0;i<types.length;i++) {
            int x=1604+8*i;
            String name=types[i];
            if (i==1 || i==3) for(int dx=-2;dx<=2;dx++) for(int z=1604;z<=1611;z++) {
                var cell=new BlockPos(x+dx,199,z);
                level.setBlock(cell,soil.defaultBlockState(),3);
                if (i==3 && Math.abs(dx)>=1) level.setBlock(cell.above(),cropBlock.defaultBlockState(),3);
            }
            var key=keys.stream().filter(k->k.getPath().contains(name)).findFirst().orElseThrow();
            var cart=BuiltInRegistries.ENTITY_TYPE.getOptional(key).orElseThrow().create(level);
            var horse=(AbstractHorse)BuiltInRegistries.ENTITY_TYPE.getOptional(id("tfc:horse")).orElseThrow().create(level);
            horse.setNoAi(true);
            horse.getClass().getMethod("setBirthTick",long.class).invoke(horse,now-10000000L);
            horse.getClass().getMethod("setFamiliarity",float.class).invoke(horse,0.5f);
            horse.setPos(x+0.5,200,1604.5);
            cart.setPos(x+0.5,200,1602.5);
            if (!level.addFreshEntity(horse) || !level.addFreshEntity(cart)) throw new IllegalStateException("spawn");
            if (cart instanceof Container c) {
                if(i==0) c.setItem(0,item("tfc:food/cabbage"));
                if(i==1) {
                    c.setItem(0,item(seed).copyWithCount(16));
                    cart.getClass().getMethod("onContentsChanged",int.class).invoke(cart,0);
                }
            }
            cart.getClass().getMethod("setPulling",Entity.class).invoke(cart,horse);
            trace("hitch "+key+" tamed="+horse.isTamed()+" adult="+!horse.isBaby()+" saddleable="+horse.isSaddleable()
                +" linked="+(cart.getClass().getMethod("getPulling").invoke(cart)==horse)
                +" slots="+(cart instanceof Container c?c.getContainerSize():0));
            lanes.add(new Lane(name,horse,cart,cart.position(),x));
        }
    }
    private static void observe(ServerLevel level) throws Exception {
        for (var v:lanes) {
            int plants=0;
            for (var p:BlockPos.betweenClosed(new BlockPos(v.x-3,200,1600),new BlockPos(v.x+3,200,1615)))
                if (BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString().equals(crop)) plants++;
            trace("result "+v.name+" linked="+(v.cart.getClass().getMethod("getPulling").invoke(v.cart)==v.horse)
                +" distance="+v.start.distanceTo(v.cart.position())+" plants="+plants
                +" stock="+(v.cart instanceof Container c?c.getItem(0).saveOptional(level.registryAccess()):"none"));
        }
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("frontier.cartProbe") || ticks<0) return;
        var level=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=101;x++) level.setChunkForced(x,100,true);
            if (ticks==90) setup(level);
            if (ticks>=110 && ticks<190)
                for (var v:lanes) v.horse.move(MoverType.SELF,new Vec3(0,0,0.12));
            if (ticks<200) return;
            observe(level);
            trace("COMPLETE lanes="+lanes.size());
        } catch(Throwable failure) {
            trace("FAIL "+failure);
            failure.printStackTrace();
        }
        ticks=-1;
        event.getServer().halt(false);
    }
}
