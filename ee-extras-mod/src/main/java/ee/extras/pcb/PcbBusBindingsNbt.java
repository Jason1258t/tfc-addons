package ee.extras.pcb;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import ee.extras.pcb.PcbCircuitDevice.Kind;
import ee.extras.pcb.PcbCircuitDevice.Part;

/** Persistent binding table: the indices must belong to the same serialized circuit. */
final class PcbBusBindingsNbt {
    static final String KEY = "BusBindings";
    private PcbBusBindingsNbt() {}

    static void write(CompoundTag tag, List<PcbWiring.BusBinding> bindings) {
        ListTag list = new ListTag();
        for (var b : bindings) {
            CompoundTag row = new CompoundTag();
            row.putInt("Part", b.moduleIndex());
            row.putString("Name", b.name());
            row.putInt("Address", b.address());
            list.add(row);
        }
        tag.put(KEY, list);
    }

    static List<PcbWiring.BusBinding> read(CompoundTag tag, List<Part> parts) {
        if (!tag.contains(KEY, Tag.TAG_LIST)) return List.of();
        ListTag list = tag.getList(KEY, Tag.TAG_COMPOUND);
        if (list.size() > parts.size()) return List.of();
        List<PcbWiring.BusBinding> result = new ArrayList<>();
        Set<Integer> indices = new HashSet<>();
        Map<Integer, Set<String>> names = new HashMap<>();
        Map<Integer, Set<Integer>> addresses = new HashMap<>();
        for (Tag entry : list) {
            CompoundTag row = (CompoundTag) entry;
            if (!row.contains("Part", Tag.TAG_INT) || !row.contains("Name", Tag.TAG_STRING)
                    || !row.contains("Address", Tag.TAG_INT)) return List.of();
            int i = row.getInt("Part"), address = row.getInt("Address");
            String name = row.getString("Name");
            if (i < 0 || i >= parts.size() || address < 0 || address >= parts.size()
                    || !PcbModuleBusNames.valid(name) || !indices.add(i)) return List.of();
            Part part = parts.get(i);
            if (part.moduleIndex() < 0 || part.moduleType() < 0 || part.moduleType() >= PcbModules.ALL.length
                    || PcbModules.ALL[part.moduleType()].busPin() < 0) return List.of();
            // The old Create representation lacks its bus node. Retain its exact stored binding,
            // but do not infer a network or change the legacy adapter's interface.
            if (part.kind() == Kind.CREATE_INTERFACE) {
                int[] pins = part.pins();
                if (pins.length == 0) {
                    // legacy unscoped Create binding retained without a network
                } else if (pins.length > 1 || pins[0] < 0
                        || !names.computeIfAbsent(pins[0], k -> new HashSet<>()).add(name)
                        || !addresses.computeIfAbsent(pins[0], k -> new HashSet<>()).add(address)) {
                    return List.of();
                }
            } else {
                int net = part.kind().l3Sensor() ? part.coilA() : part.a();
                if (net < 0 || !names.computeIfAbsent(net, k -> new HashSet<>()).add(name)
                        || !addresses.computeIfAbsent(net,k -> new HashSet<>()).add(address)) return List.of();
            }
            result.add(new PcbWiring.BusBinding(i,name,address));
        }
        // No partial table from a corrupted save: do not direct a name to a different device.
        for (int i=0;i<parts.size();i++) {
            Part p=parts.get(i);
            if (p.moduleType() >= 0 && p.moduleType() < PcbModules.ALL.length && PcbModules.ALL[p.moduleType()].busPin() >= 0 && !indices.contains(i))
                return List.of();
        }
        return List.copyOf(result);
    }

    /** Legacy saves omitted bindings. Recover only if the physical board compiles to exactly the saved circuit. */
    static List<PcbWiring.BusBinding> fromTopology(CompoundTag topology,List<Part> saved) {
        if (topology == null || topology.isEmpty()) return List.of();
        var compiled=PcbWiring.compileAll(topology);
        if (compiled.error()!=null || compiled.parts().size()!=saved.size()) return List.of();
        for (int i=0;i<saved.size();i++) {
            Part a=saved.get(i), b=compiled.parts().get(i);
            if (a.kind()!=b.kind() || a.a()!=b.a() || a.b()!=b.b() || a.ohms()!=b.ohms()
                    || a.coilA()!=b.coilA() || a.coilB()!=b.coilB() || a.threshold()!=b.threshold()
                    || a.normallyClosed()!=b.normallyClosed() || a.moduleIndex()!=b.moduleIndex()
                    || a.moduleType()!=b.moduleType() || a.alternate()!=b.alternate()
                    || !Arrays.equals(a.pins(),b.pins())) return List.of();
        }
        return compiled.bus();
    }
}
