package frontier.devtest;

import com.sun.management.GarbageCollectorMXBean;
import com.sun.management.ThreadMXBean;
import frontier.FactoriaCoreBlockEntity;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryType;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One observational interval in a disposable copy. No ticket, GC, world edits or heap dumps. */
@EventBusSubscriber(modid="frontier_devtest")
public final class VisitAllocation18 {
    private static final String LOG="FRONTIER ALLOC18 ";
    private static final BlockPos SITE=new BlockPos(3202,200,3207);
    private static final int PERIOD=200, WINDOWS=18;
    private static final Set<UUID> cohort=new HashSet<>();
    private static final Set<String> pools=new HashSet<>();
    private static List<GarbageCollectorMXBean> collectors;
    private static ThreadMXBean threads;
    private static long tid, start, previous, lastBytes, lastTime, lastCollection;
    private static boolean running, started, finished;
    private static int windows;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-alloc18").requires(s->s.hasPermission(4));
        for (String action:List.of("start","report")) {
            cmd.then(Commands.literal(action).executes(c->{
                String message;
                try {
                    var level=c.getSource().getLevel();
                    if (action.equals("start")) {
                        begin(level);
                        message="started warmup="+PERIOD+" windows="+WINDOWS;
                    } else {
                        check(finished && !running && windows==WINDOWS,"incomplete");
                        verify(level);
                        message="observed samples="+windows+" ticks="+(windows*PERIOD);
                    }
                } catch (RuntimeException | LinkageError failure) {
                    running=false;
                    System.out.println("ASSERTFAIL "+LOG+failure);
                    c.getSource().sendFailure(Component.literal("ASSERTFAIL "+LOG+failure));
                    return 0;
                }
                System.out.println(LOG+message);
                c.getSource().sendSuccess(()->Component.literal(LOG+message),false);
                return 1;
            }));
        }
        event.getDispatcher().register(cmd);
    }

    private static void check(boolean ok,String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private static void begin(ServerLevel level) {
        check(!started && level==level.getServer().overworld() && level.getServer().isSameThread()
                && !Boolean.getBoolean("frontier.visit18.disposable"),"wrong invocation");
        started=true;
        threads=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        check(threads!=null && threads.isThreadAllocatedMemorySupported() && threads.isThreadAllocatedMemoryEnabled(),
                "allocation counter unavailable");
        for (var pool:ManagementFactory.getMemoryPoolMXBeans())
            if (pool.getType()==MemoryType.HEAP) pools.add(pool.getName());
        collectors=ManagementFactory.getPlatformMXBeans(GarbageCollectorMXBean.class);
        check(!pools.isEmpty() && !collectors.isEmpty(),"GC counters unavailable");
        tid=Thread.currentThread().threadId();
        start=level.getGameTime();
        previous=start-1;
        verify(level);
        running=true;
    }

    private static void verify(ServerLevel level) {
        check(level.getServer().getPlayerCount()==0 && level.players().isEmpty() && level.getChunkSource().getChunkNow(SITE.getX() >> 4,SITE.getZ() >> 4)!=null,
                "players or missing site");
        var core=(FactoriaCoreBlockEntity)level.getBlockEntity(SITE);
        check(core!=null && core.activeNpcs().size()==6,"roster");
        var current=new HashSet<UUID>();
        for (var resident:core.activeNpcs()) {
            var entity=level.getEntity(resident.uuid());
            check(current.add(resident.uuid()) && entity!=null && entity.isAlive(),"missing or duplicate body");
        }
        if (cohort.isEmpty()) cohort.addAll(current);
        check(cohort.equals(current),"cohort changed");
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!running) return;
        try {
            var level=event.getServer().overworld();
            long tick=level.getGameTime();
            check((tick==previous+1 || previous==start-1 && tick==start+1)
                    && Thread.currentThread().threadId()==tid,"clock or thread changed");
            previous=tick;
            if (tick==start || (tick-start)%PERIOD!=0) return;
            long time=System.nanoTime(), bytes=threads.getCurrentThreadAllocatedBytes();
            check(bytes>=0 && bytes>=lastBytes,"counter reset");
            verify(level);
            long gcEnd=lastCollection, after=-1, collections=0;
            for (var gc:collectors) {
                check(gc.getCollectionCount()>=0,"unknown collection count");
                collections+=gc.getCollectionCount();
                var info=gc.getLastGcInfo();
                if (info==null || info.getEndTime()<=gcEnd) continue;
                gcEnd=info.getEndTime();
                var usage=info.getMemoryUsageAfterGc();
                check(usage.keySet().containsAll(pools),"incomplete heap pools");
                after=0;
                for (String pool:pools) after+=usage.get(pool).getUsed();
            }
            if (tick>start+PERIOD) {
                windows++;
                System.out.println(LOG+"window="+windows+" tick="+tick+" nanos="+(time-lastTime)
                        +" allocated="+(bytes-lastBytes)+" collections="+collections
                        +" latestGcEndMs="+gcEnd+" afterGcHeap="+after);
            }
            lastTime=time;
            lastBytes=bytes;
            lastCollection=gcEnd;
            if (windows==WINDOWS) {
                running=false;
                finished=true;
            }
        } catch (RuntimeException | LinkageError failure) {
            running=false;
            System.out.println("ASSERTFAIL "+LOG+failure);
        }
    }
}
