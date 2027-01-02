package frontier;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/** Single-thread cost of the exact registry method. Never starts a server or loads a world. */
public final class RegistryCost1198 {
    private static volatile VisitorRecoveryRegistry.Intent sink;
    private static final ThreadMXBean THREADS=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private static final UUID OWNER=new UUID(1198,1);
    private static final BlockPos SITE=new BlockPos(3202,200,3207);

    private static void check(boolean test) {
        if (!test) throw new AssertionError();
    }

    private static VisitorIdentity id(int n) {
        return new VisitorIdentity(new UUID(1245,n),OWNER,"minecraft:overworld",SITE);
    }

    private static long allocated() {
        return THREADS.getThreadAllocatedBytes(Thread.currentThread().threadId());
    }

    private static void measure(int size) {
        var registry=new VisitorRecoveryRegistry();
        check(registry.next()==null);
        for (int i=0;i<size;i++) registry.begin(id(i),i%2==0?SITE.east():null);
        if (size==4096) {
            try {
                registry.begin(id(size),null);
                throw new AssertionError("limit bypassed");
            } catch (IllegalArgumentException expected) { /* bounded registry */ }
        }
        check(registry.markRetiring(id(0)));
        var tag=registry.save(new CompoundTag(),null);
        var copy=VisitorRecoveryRegistry.load(tag,null);
        var other=new VisitorIdentity(id(0).npc(),new UUID(1198,2),"minecraft:overworld",SITE);
        check(!copy.release(other) && !copy.markRetiring(other));
        for (int i=0;i<size;i++) {
            var next=copy.next();
            check(next.equals(registry.get(id(i).npc())) && next.retiring()==(i==0));
        }
        check(copy.next().id().equals(id(0)));
        for (int i=0;i<2048;i++) sink=copy.next();
        int loops=8192;
        long before=allocated();
        for (int i=0;i<loops;i++) sink=copy.next();
        long bytes=allocated()-before;
        check(bytes>=0 && copy.release(id(0)) && !copy.release(id(0)));
        var seen=new java.util.HashSet<UUID>();
        for (int i=1;i<size;i++) check(seen.add(copy.next().id().npc()));
        check(!seen.contains(id(0).npc()) && seen.size()==size-1);
        System.out.printf("rows=%d reads=%d allocatedBytes=%d bytesPerRead=%.2f kept=%d%n",
                size,loops,bytes,(double)bytes/loops,seen.size());
    }

    public static void main(String[] args) {
        check(THREADS.isThreadAllocatedMemorySupported() && THREADS.isThreadAllocatedMemoryEnabled());
        System.out.println("JDK "+Runtime.version()+" "+System.getProperty("os.arch"));
        measure(6);
        measure(4096);
    }
}
