package ee.extras.pcb;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;

/** Устройство платы без игрового мира: точная скомпилированная схема и сохранённая таблица шины. */
final class PcbChecks {
    private PcbChecks() {}

    /** NBT платы по результату compileAll — тот же формат, что BlockEntity пишет в устройство. */
    static CompoundTag tag(PcbWiring.Compiled compiled, int terminals) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("CircuitVersion", PcbTopology.VERSION);
        tag.putInt("Terminals", terminals);
        var list = new ListTag();
        for (var part : compiled.parts()) {
            CompoundTag t = new CompoundTag();
            t.putString("Kind", part.kind().name());
            t.putInt("A", part.a());
            t.putInt("B", part.b());
            t.putDouble("Ohms", part.ohms());
            t.putInt("CoilA", part.coilA());
            t.putInt("CoilB", part.coilB());
            t.putDouble("Threshold", part.threshold());
            t.putBoolean("NormallyClosed", part.normallyClosed());
            t.putInt("ModuleIndex", part.moduleIndex());
            t.putInt("ModuleType", part.moduleType());
            t.putInt("Alternate", part.alternate());
            t.putIntArray("Pins", part.pins());
            list.add(t);
        }
        tag.put("Circuit", list);
        PcbBusBindingsNbt.write(tag, compiled.bus()); // точная скомпилированная таблица, не отражённое поле устройства
        return tag;
    }

    /** Свежее устройство, прочитавшее этот NBT (путь выгрузки/загрузки без injection полей). */
    static PcbCircuitDevice device(CompoundTag tag) throws Exception {
        var ctor = DevicesSavedData.class.getDeclaredConstructor(ServerLevel.class);
        ctor.setAccessible(true);
        var dev = new PcbCircuitDevice(null, BlockPos.ZERO, ctor.newInstance((Object) null), null);
        dev.read(tag);
        return dev;
    }
}
