import me.lucko.spark.proto.SparkSamplerProtos.SamplerData;
import me.lucko.spark.proto.SparkSamplerProtos.ThreadNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** JDK 21, spark 1.10.124. Read only the two local files. No export of server metadata. */
class ReadSpark1198 {
    // Count the outermost match only, never add both caller and callee samples.
    static double inclusive(ThreadNode t,List<Integer> refs,String prefix,Set<Integer> seen) {
        double ms=0;
        for(int i:refs) {
            if(!seen.add(i)) throw new IllegalStateException("repeated node "+i);
            var n=t.getChildren(i);
            ms+=n.getClassName().replace('/','.').startsWith(prefix)
                    ?n.getTimes(0):inclusive(t,n.getChildrenRefsList(),prefix,seen);
        }
        return ms;
    }

    static void report(Path file,String sha,int entities,boolean memory) throws Exception {
        byte[] bytes=Files.readAllBytes(file);
        if(!sha.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))))
            throw new IllegalArgumentException("profile changed");
        var data=SamplerData.parseFrom(bytes);
        var t=data.getThreads(0);
        if(data.getThreadsCount()!=1 || !t.getName().equals("Server thread") || t.getTimesCount()!=1
                || data.getTimeWindowStatisticsMap().size()!=1) throw new IllegalArgumentException("profile scope");
        var w=data.getTimeWindowStatisticsMap().values().iterator().next();
        var meta=data.getMetadata();
        if(w.getEntities()!=entities || w.getTicks()!=400) throw new IllegalArgumentException("unexpected cohort");
        if(memory) {
            var stats=meta.getPlatformStatistics();
            var usage=stats.getMemory();
            var pools=new java.util.TreeMap<String,Long>();
            for(var pool:usage.getPoolsList()) {
                if(!pool.hasCollectionUsage() || pool.getCollectionUsage().getUsed()<0
                        || pools.put(pool.getName(),pool.getCollectionUsage().getUsed())!=null)
                    throw new IllegalStateException("unknown or repeated collection usage");
            }
            if(!pools.keySet().equals(Set.of("G1 Eden Space","G1 Survivor Space","G1 Old Gen")))
                throw new IllegalStateException("unexpected memory pools");
            // Per-pool last collection data need not be from one collection.
            long sum=pools.values().stream().mapToLong(Long::longValue).sum();
            System.out.printf(Locale.ROOT,"%s entities=%d heapBytes=%d collectionUsageBytes=%s sumBytes=%d%n",
                    file.getFileName(),entities,usage.getHeap().getUsed(),pools,sum);
            return;
        }
        System.out.printf(Locale.ROOT,"%s %s entities=%d chunks=%d ticks=%d windowMs=%d tps=%.8f medianMs=%.6f maxMs=%.6f%n",
                file.getFileName(),sha,entities,w.getChunks(),w.getTicks(),w.getDuration(),w.getTps(),w.getMsptMedian(),w.getMsptMax());
        System.out.printf(Locale.ROOT,"profileMs=%d ticks=%d interval=%d samplesMs=%.0f%n",
                meta.getEndTime()-meta.getStartTime(),meta.getNumberOfTicks(),meta.getInterval(),t.getTimes(0));
        for(String prefix:List.of("frontier.","frontier.Visitor","de.markusbordihn.easynpc.")) {
            double ms=inclusive(t,t.getChildrenRefsList(),prefix,new HashSet<>());
            System.out.printf(Locale.ROOT,"%s inclusiveMs=%.0f share=%.4f%%%n",prefix,ms,100*ms/t.getTimes(0));
        }
    }

    public static void main(String[] args) throws Exception {
        var dir=Path.of(args[0]);
        boolean memory=args.length==2 && args[1].equals("--memory");
        report(dir.resolve("profile-2026-12-30_16.13.53.sparkprofile"),
                "8558b3d627c9f613dbc0953282fd90e08c1114a098f48058ed79c5f0f9b7c117",0,memory);
        report(dir.resolve("profile-2026-12-30_16.14.15.sparkprofile"),
                "f34c31c11870ef6801be1cc30f7dae0775e735044cbc2ca2558c027ca13a7b04",6,memory);
    }
}
