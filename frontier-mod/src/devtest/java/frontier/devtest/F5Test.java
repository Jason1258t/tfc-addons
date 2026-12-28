package frontier.devtest;

import frontier.HorseTeam;
import frontier.SowingJob;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Disposable overworld only. No injected plants, horse motion or item removals. */
@EventBusSubscriber(modid="frontier_devtest")
public final class F5Test {
    private static final UUID ORDER=new UUID(7,5);
    private static final BlockPos FIRST=SupplyTest.TARGET.offset(3,-1,-3);
    private static final Direction SOUTH=Direction.SOUTH;
    private static int ticks=-1;
    private static String outcome="FRONTIER F5 not started";
    private static AbstractHorse horse;
    private static Entity drill;
    private static Vec3 npcStart;
    private static SowingJob.View last;

    private static void trace(String line) { System.out.println("FRONTIER F5 "+line+" tick="+ticks); }
    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-f5-test").requires(src -> src.hasPermission(2));
        cmd.then(Commands.literal("start").executes(c -> {
            if (ticks!=-1) return 0;
            ticks=0;
            outcome="FRONTIER F5 running";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER F5 START"),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c -> {
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return outcome.startsWith("FRONTIER F5 PASS") ? 1 : 0;
        }));
        event.getDispatcher().register(cmd);
    }

    private static void setup(ServerLevel l) throws Exception {
        SupplyTest.level=l;
        SupplyTest.start();
        // The two safety margins and planting strip span x=1626..1630 on the east edge of the platform.
        // Leave the warehouse at x=1625 and the legacy control pavilion at x=1620..1622 intact.
        for (var p:BlockPos.betweenClosed(FIRST.offset(-2,1,-3),FIRST.offset(2,1,7)))
            check(l.isEmptyBlock(p),"fixture overlaps "+p+" "+l.getBlockState(p));
        StandCalendar.set(l,3000);
        var soil=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
        for (var p:BlockPos.betweenClosed(FIRST.offset(-3,-1,-3),FIRST.offset(3,-1,7)))
            l.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (var p:BlockPos.betweenClosed(FIRST.west(),FIRST.south(3).east()))
            l.setBlock(p,soil.defaultBlockState(),3);
        var moisture=Class.forName("net.dries007.tfc.common.blocks.soil.FarmlandBlock")
                .getMethod("getInstantHydration",Level.class,BlockPos.class);
        int h=(int)moisture.invoke(null,l,FIRST);
        if (h<10) {
            for (int z=0;z<4;z++) l.setBlock(FIRST.east(3).south(z),Blocks.WATER.defaultBlockState(),3);
            h=(int)moisture.invoke(null,l,FIRST);
        }
        var climate=Class.forName("net.dries007.tfc.util.climate.Climate")
                .getMethod("getInstantTemperature",Level.class,BlockPos.class);
        float temp=(float)climate.invoke(null,l,FIRST.above());
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        for (int i=0;i<12 && (temp>26 || temp< -9);i++) {
            clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,8*24000L);
            temp=(float)climate.invoke(null,l,FIRST.above());
        }
        trace("soil moisture="+h+" temperature="+temp);
    }

    private static SowingJob.View assign() {
        return SowingJob.assign(SupplyTest.owner,SupplyTest.CORE,SupplyTest.farmer,ORDER,horse.getUUID(),
                drill.getUUID(),FIRST,SOUTH,4);
    }
    private static void refuse(String reason,String expected) {
        try { assign(); } catch (IllegalArgumentException denied) {
            check(denied.getMessage().contains(expected),"unexpected refusal for "+reason+": "+denied);
            check(!HorseTeam.attached(horse,drill),"reservation leaked");
            trace("refused "+reason+" "+denied.getMessage());
            return;
        }
        throw new AssertionError("accepted "+reason);
    }
    private static void harness(ServerLevel l) throws Exception {
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        long now=(long)clock.getClass().getMethod("getTicks").invoke(clock);
        horse=(AbstractHorse)BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:horse")).orElseThrow().create(l);
        horse.getClass().getMethod("setBirthTick",long.class).invoke(horse,now-10000000L);
        horse.getClass().getMethod("setFamiliarity",float.class).invoke(horse,.5f);
        horse.setPos(Vec3.atBottomCenterOf(FIRST.above()));
        drill=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfcastikorcarts:seed_drill/maple"))
                .orElseThrow().create(l);
        drill.setPos(Vec3.atBottomCenterOf(FIRST.above().north(2)));
        check(l.addFreshEntity(horse) && l.addFreshEntity(drill),"spawn");
        npcStart=l.getEntity(SupplyTest.farmer).position();
        var container=(Container)drill;
        container.setItem(0,SupplyTest.item(SupplyTest.SEED).copyWithCount(11));
        refuse("11/12","семена");
        container.setItem(0,SupplyTest.item(SupplyTest.SEED).copyWithCount(12));
        var barrier=FIRST.south().east(2).above();
        l.setBlock(barrier,Blocks.STONE.defaultBlockState(),3);
        refuse("obstruction","MARGIN");
        l.setBlock(barrier,Blocks.AIR.defaultBlockState(),3);
        var occupied=FIRST.south(3).west().above();
        l.setBlock(occupied,Blocks.CHEST.defaultBlockState(),3);
        refuse("occupied bed","OCCUPIED");
        check(l.getBlockState(occupied).is(Blocks.CHEST),"overwrote a chest");
        l.setBlock(occupied,Blocks.AIR.defaultBlockState(),3);
        var start=assign();
        check(start.equals(assign()) && start.remaining()==12 && HorseTeam.attached(horse,drill)
                && SowingJob.busy(l,SupplyTest.farmer) && SowingJob.reserved(l,FIRST.east()),"initial "+start);
        trace("assigned "+start+" horse="+horse.getUUID()+" drill="+drill.getUUID()+" farmer="+npcStart);
    }

    private static boolean observe(ServerLevel l) {
        var current=SowingJob.view(l,SupplyTest.farmer);
        var npc=l.getEntity(SupplyTest.farmer);
        if (!current.equals(last) || ticks%100==0) {
            trace(current+" h="+horse.position()+" drill="+drill.position()+" npc="+npc.position());
            last=current;
        }
        check(!current.phase().equals("HELD"),"disputed "+current);
        if (!current.phase().equals("DONE")) return false;
        int plants=0;
        var crop=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:crop/cabbage")).orElseThrow();
        for (var p:BlockPos.betweenClosed(FIRST.offset(-3,1,-3),FIRST.offset(3,1,7))) {
            if (!l.getBlockState(p).is(crop)) continue;
            check(Math.abs(p.getX()-FIRST.getX())<=1 && p.getZ()>=FIRST.getZ() && p.getZ()<=FIRST.getZ()+3,
                    "outside "+p);
            plants++;
        }
        double walked=npc.position().distanceTo(npcStart);
        double drawn=drill.getZ()-FIRST.getZ()+1.5;
        check(l.getBlockState(SupplyTest.TARGET).is(Blocks.CHEST) && plants==12 && ((Container)drill).isEmpty() && current.planted()==12 && current.remaining()==0
                && current.equals(assign()) && walked>5 && drawn>4.5 && !HorseTeam.attached(horse,drill)
                && !SowingJob.busy(l,SupplyTest.farmer) && !SowingJob.reserved(l,FIRST),"end "+current);
        outcome="FRONTIER F5 PASS planted=12 seeds=0 outside=0 replay=true released=true npc="+walked+" drill="+drawn;
        return true;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (ticks<0) return;
        var l=event.getServer().overworld();
        try {
            if (++ticks==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) l.setChunkForced(x,z,true);
            if (ticks<90) return;
            if (ticks==90) setup(l);
            check(ticks<700,"timeout "+last);
            if (horse==null) {
                if (SupplyTest.context().town().independent(SupplyTest.farmer)!=null) harness(l);
                return;
            }
            if (!observe(l)) return;
        } catch (Throwable failure) {
            failure.printStackTrace();
            outcome="FRONTIER F5 FAIL "+failure;
        }
        System.out.println(outcome+" tick="+ticks);
        ticks=-2;
        l.players().remove(SupplyTest.owner);
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) l.setChunkForced(x,z,false);
    }
}
