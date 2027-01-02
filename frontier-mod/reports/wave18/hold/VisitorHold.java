package frontier;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;

/** Per EntityStorage. Detached copies only. Never resolves or constructs an entity. */
public final class VisitorHold {
    public interface Lifetime {
        void frontier$unloaded(long chunk);
    }
    private final Map<Long,List<CompoundTag>> pending = new ConcurrentHashMap<>();

    private static boolean sameChunk(CompoundTag root, ChunkPos pos, int version) {
        int[] coords=root.getIntArray("Position");
        return coords.length==2 && coords[0]==pos.x && coords[1]==pos.z
                && root.contains("DataVersion",Tag.TAG_INT) && root.getInt("DataVersion")==version;
    }

    private static void collect(ListTag list, HashSet<UUID> seen, HashSet<UUID> duplicates) {
        for (int i=0;i<list.size();i++) {
            var entity=list.getCompound(i);
            if (entity.hasUUID("UUID")) {
                var id=entity.getUUID("UUID");
                if (!seen.add(id)) duplicates.add(id);
            }
            if (entity.contains("Passengers")) collect(entity.getList("Passengers",Tag.TAG_COMPOUND),seen,duplicates);
        }
    }

    // Runs in a read completion. No world, registry, API or DataFixer access here.
    public void capture(ChunkPos pos, CompoundTag root, int version) {
        unload(pos.toLong());
        if (root==null || !sameChunk(root,pos,version)) return;
        var list=root.getList("Entities",Tag.TAG_COMPOUND);
        var selected=new ArrayList<CompoundTag>();
        for (int i=0;i<list.size();i++) {
            var npc=list.getCompound(i);
            if ("easy_npc:humanoid".equals(npc.getString("id")) && npc.hasUUID("UUID")
                    && !npc.contains("Passengers")
                    && npc.getString("CustomIdentifier").startsWith("frontier:visitor/")) selected.add(npc.copy());
        }
        if (selected.isEmpty()) return;
        var duplicates=new HashSet<UUID>();
        collect(list,new HashSet<>(),duplicates);
        selected.removeIf(npc->duplicates.contains(npc.getUUID("UUID")));
        if (!selected.isEmpty()) pending.put(pos.toLong(),List.copyOf(selected));
    }

    // The server thread supplies only registered, unloaded identities from this dimension.
    public CompoundTag merge(ChunkPos pos, CompoundTag next, int version, String dimension,
                             Function<UUID,VisitorIdentity> resolve) {
        var saved=pending.get(pos.toLong());
        if (saved==null) return next;
        if (next!=null && (!sameChunk(next,pos,version) || !next.contains("Entities",Tag.TAG_LIST)
                || next.getList("Entities",Tag.TAG_COMPOUND).size()!=((ListTag)next.get("Entities")).size()))
            throw new IllegalStateException("Unexpected entity storage envelope");
        var seen=new HashSet<UUID>();
        if (next!=null) collect(next.getList("Entities",Tag.TAG_COMPOUND),seen,new HashSet<>());
        CompoundTag result=next;
        for (var raw:saved) {
            UUID id=raw.getUUID("UUID");
            if (!seen.add(id)) continue;
            var expected=resolve.apply(id);
            if (expected==null || !expected.npc().equals(id) || !expected.dimension().equals(dimension)
                    || !expected.marker().toString().equals(raw.getString("CustomIdentifier"))) continue;
            if (result==null) {
                result=new CompoundTag();
                result.putInt("DataVersion",version);
                result.putIntArray("Position",new int[]{pos.x,pos.z});
                result.put("Entities",new ListTag());
            } else if (result==next) result=next.copy();
            result.getList("Entities",Tag.TAG_COMPOUND).add(raw.copy());
        }
        return result;
    }

    public void unload(long chunk) { pending.remove(chunk); }
    public boolean has(long chunk) { return pending.containsKey(chunk); }
}
