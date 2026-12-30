package ee.extras.pcb;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.codec.StreamCodec;

/** Проверка фактических wire-форматов двух ответов редактора, без игрового мира. */
public final class PcbEditorPacketCheck {
    private PcbEditorPacketCheck() {}

    public static void main(String[] args) {
        var names = PcbEditorPackets.LibraryNames.CODEC;
        var sim = PcbEditorPackets.SimState.CODEC;
        roundtrip(names, new PcbEditorPackets.LibraryNames(9, List.of()));
        roundtrip(sim, new PcbEditorPackets.SimState(9, false, "", "", 0, 0, 0, 0, false, false, ""));
        roundtrip(names, new PcbEditorPackets.LibraryNames(1234, List.of("Тест", "A", "界".repeat(40))));
        roundtrip(sim, new PcbEditorPackets.SimState(1234, true, "Напряжение", "В", -24.5, 0.125, 3.0625,
                5_000_000_000L, true, false, "Ограничение"));
        roundtrip(sim, new PcbEditorPackets.SimState(42, false, "I", "А", 1, -2, 3, 10, false, true, ""));
        System.out.println("PCB editor packet roundtrips: 5/5");
    }

    private static <T> void roundtrip(StreamCodec<ByteBuf, T> codec, T expected) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            codec.encode(buffer, expected);
            T actual = codec.decode(buffer);
            if (!expected.equals(actual) || buffer.isReadable()) {
                throw new AssertionError("Передача данных: ожидалось " + expected + ", получено " + actual);
            }
        } finally {
            buffer.release();
        }
    }
}
