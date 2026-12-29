package frontier;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.ZipFile;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

/** Recipe fingerprint, deadline and receipt binding. No fake barrel or RecipeManager. */
final class WheelChecks {
    static final UUID ORDER=new UUID(18,19);
    static final BlockPos SOURCE=new BlockPos(-29,172,26), TARGET=SOURCE.east(4);
    static final String DIM="minecraft:overworld";
    static final long CREATED=7056000, SEALED=7040100;

    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    static JsonObject json(String jar,String key) throws Exception {
        String mods=System.getenv().getOrDefault("MODS",System.getProperty("user.home")+"/.cache/tfc-plans/pack/mods");
        try (var zip=new ZipFile(Path.of(mods,jar).toFile());
             var reader=new InputStreamReader(zip.getInputStream(zip.getEntry(key)),StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    static void recipe() throws Exception {
        var real=json("Firmalife-NeoForge-1.21.1-3.0.14.jar","data/firmalife/recipe/barrel_sealed/gouda_wheel.json");
        var expected=CheeseWheelBatch.class.getDeclaredField("EXPECTED");
        expected.setAccessible(true);
        check(real.equals(expected.get(null)));
        var words=json("TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar","assets/tfc/lang/ru_ru.json");
        check(words.get("fluid.tfc.salt_water").getAsString().equals("Солёная вода"));
        check(words.get("fluid.tfc.brine").getAsString().equals("Рассол"));
    }

    static void invalid(UUID order,BlockPos from,BlockPos to,int amount,long created) {
        try {
            new CheeseWheelBatch(order,from,to,amount,created);
            throw new AssertionError();
        } catch (IllegalArgumentException ok) {}
    }

    static void edges() {
        for (int volume:new int[]{0,250,749,751,999,1001,1500,2000,4000})
            invalid(ORDER,SOURCE,TARGET,volume,CREATED);
        for (long sentinel=-4;sentinel<0;sentinel++) invalid(ORDER,SOURCE,TARGET,750,sentinel);
        invalid(LandBook.NONE,SOURCE,TARGET,750,CREATED);
        invalid(ORDER,SOURCE,SOURCE,750,CREATED);
        var a=SOURCE.mutable();
        var b=TARGET.mutable();
        var lot=new CheeseWheelBatch(ORDER,a,b,750,CREATED);
        a.move(5,0,0);
        b.move(-5,0,0);
        check(lot.source().equals(SOURCE) && lot.receiver().equals(TARGET));
        long expiry=CREATED+176000;
        check(CheeseWheelBatch.lasts(expiry-16002,expiry));
        for (long start:new long[]{-1,expiry-16001,expiry-16000,expiry,Long.MAX_VALUE-4})
            check(!CheeseWheelBatch.lasts(start,expiry));
        check(!CheeseWheelBatch.lasts(Long.MAX_VALUE-4,Long.MAX_VALUE));
    }

    static CheeseWheelBatch lot(int amount) {
        return new CheeseWheelBatch(ORDER,SOURCE,TARGET,amount,CREATED);
    }

    static void verify(CheeseWheelBatch lot,CompoundTag source,CompoundTag target,boolean collected) {
        check(source.equals(lot.receipt(DIM,SEALED,false)) && target.equals(lot.receipt(DIM,SEALED,collected)));
        check(lot.paired(DIM,SEALED,source,target) && lot.paired(DIM,SEALED+16001,source,target));
        check(!lot.paired(DIM,SEALED-1,source,target) && !lot.paired("minecraft:the_nether",SEALED,source,target));
        check(!lot(1750-lot.saltWater()).paired(DIM,SEALED,source,target));
        check(!new CheeseWheelBatch(new UUID(18,20),SOURCE,TARGET,lot.saltWater(),CREATED).paired(DIM,SEALED,source,target));
        check(!new CheeseWheelBatch(ORDER,SOURCE,TARGET.east(),lot.saltWater(),CREATED).paired(DIM,SEALED,source,target));
        check(!new CheeseWheelBatch(ORDER,SOURCE,TARGET,lot.saltWater(),CREATED+1).paired(DIM,SEALED,source,target));
        for (String key:source.getAllKeys()) {
            var broken=source.copy();
            broken.remove(key);
            check(!lot.paired(DIM,SEALED,broken,target) && !lot.paired(DIM,SEALED,source,broken));
        }
        var corrupt=target.copy();
        corrupt.putLong("Sealed",SEALED-1);
        check(!lot.paired(DIM,SEALED,source,corrupt));
        corrupt=source.copy();
        corrupt.putBoolean("Collected",true);
        check(!lot.paired(DIM,SEALED,corrupt,target));
    }

    public static void main(String[] args) throws Exception {
        var path=Path.of(args[1]);
        if (args[0].equals("wheelSeed")) {
            recipe();
            edges();
            var root=new CompoundTag();
            for (int amount:new int[]{750,1000}) {
                root.put("Used"+amount,lot(amount).receipt(DIM,SEALED,false));
                root.put("Receiver"+amount,lot(amount).receipt(DIM,SEALED,amount==1000));
            }
            NbtIo.writeCompressed(root,path);
            System.out.println("WHEEL18 recipe, localisation, deadlines and two persisted pairs PASS");
        } else {
            var root=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
            for (int amount:new int[]{750,1000})
                verify(lot(amount),root.getCompound("Used"+amount),root.getCompound("Receiver"+amount),amount==1000);
            Files.delete(path);
            System.out.println("WHEEL18 cold NBT, sealed and collected bindings, altered receipts PASS");
        }
    }
}
