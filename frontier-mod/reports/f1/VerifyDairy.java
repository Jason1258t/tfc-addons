import java.io.*;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.InflaterInputStream;
import net.minecraft.nbt.*;

/** Independent disk check of the three stopped orders and the final barrel chunk (inline zlib like C1). */
class VerifyDairy {
    static void require(boolean valid, String why) { if (!valid) throw new AssertionError(why); }

    static CompoundTag chunk(Path world) throws IOException {
        try (var file = new RandomAccessFile(world.resolve("region/r.3.3.mca").toFile(), "r")) {
            file.seek(4L * (4 + 32 * 4)); // (100,100)
            int loc = file.readInt();
            file.seek((loc >>> 8) * 4096L);
            int length = file.readInt() - 1;
            require(length > 0 && length <= (loc & 255) * 4096 - 5 && file.readByte() == 2, "chunk format");
            byte[] raw = new byte[length];
            file.readFully(raw);
            try (var in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(raw)))) {
                return NbtIo.read(in, NbtAccounter.create(32L << 20));
            }
        }
    }

    static void bucket(CompoundTag stack, boolean filled) {
        var components = stack.getCompound("components");
        require(stack.getString("id").equals("tfc:wooden_bucket") && stack.getInt("count") == 1
                && components.getString("minecraft:custom_name").contains("F1-17"), "bucket");
        if (filled) milk(components.getCompound("tfc:fluid"));
        else require(!components.contains("tfc:fluid"), "expected empty");
    }

    static void milk(CompoundTag fluid) {
        require(fluid.getString("id").equals("minecraft:milk") && fluid.getInt("amount") == 1000, "milk " + fluid);
    }

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args[0]);
        CompoundTag first = null;
        for (String step : new String[]{"milk", "pour", "return"}) {
            var data = NbtIo.readCompressed(dir.resolve(step+".dat"), NbtAccounter.create(8L << 20)).getCompound("data");
            String phase = switch(step) { case "milk" -> "POUR"; case "pour" -> "RETURN"; default -> "DONE"; };
            require(!data.getBoolean("Quarantined") && !data.contains("HeldInventory")
                    && phase.equals(data.getString("Phase")), "phase " + data);
            if (first == null) first = data;
            for (String id : new String[]{"Order","Worker","Cow","Owner","Town","Vacancy"})
                require(first.getUUID(id).equals(data.getUUID(id)), "identity "+id);
            if (phase.equals("DONE")) require(!data.contains("Cargo"), "extra cargo");
            else bucket(data.getCompound("Cargo"), phase.equals("POUR"));
            System.out.println("F1 DISK "+phase+" order="+data.getUUID("Order")+" cargo="+data.getCompound("Cargo"));
        }
        var chunk = chunk(dir.resolve("world"));
        var receipt = chunk.getCompound("neoforge:attachments").getCompound("frontier:dairy_receipt");
        UUID order = first.getUUID("Order");
        require(receipt.getUUID("Order").equals(order) && receipt.getString("Step").equals("POURED")
                && receipt.getLong("Barrel") == first.getLong("Barrel") && receipt.getInt("Amount") == 1000, "receipt");
        int found = 0;
        for (Tag tag : chunk.getList("block_entities", Tag.TAG_COMPOUND)) {
            var be = (CompoundTag)tag;
            if (be.getInt("y") != 200) continue;
            if (be.getInt("x")==1610 && be.getInt("z")==1604) {
                var items = be.getList("Items",Tag.TAG_COMPOUND);
                require(items.size()==1 && items.getCompound(0).getByte("Slot")==0
                        && order.equals(be.getCompound("NeoForgeData").getUUID("FrontierDairyOrder")), "return");
                bucket(items.getCompound(0),false);
                found |= 1;
            }
            if (be.getInt("x")==1614 && be.getInt("z")==1611) {
                milk(be.getCompound("inventory").getCompound("tank").getCompound("Fluid"));
                found |= 2;
            }
        }
        require(found==3,"endpoints");
        System.out.println("F1 DISK PASS chest=1 empty F1-17 barrel=1000 minecraft:milk receipt=POURED");
    }
}
