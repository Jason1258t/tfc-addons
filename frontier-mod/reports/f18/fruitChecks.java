package frontier;

import frontier.FieldAccess.Plot;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.jar.JarFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** No world or Mixin runtime. Real class descriptors and a separate JVM round trip for BE components. */
final class FruitChecks {
    static HolderLookup.Provider lookup;
    static final ResourceLocation WORLD = ResourceLocation.parse("minecraft:overworld");
    static final BlockPos SITE = new BlockPos(15,100,15);
    static final Plot PLOT = new Plot(id(1),id(2),id(3),id(4),SITE.west(4),SITE.west(2),SITE.below(),true);
    static final String STEM = "FrontierPumpkinStem", FRUIT = "FrontierPumpkinFruit";

    static UUID id(int n) { return new UUID(18,n); }
    static void check(boolean ok,String name) { if (!ok) throw new AssertionError(name); }

    static ClassNode read(JarFile jar,String cl) throws Exception {
        var node = new ClassNode();
        try (var stream = jar.getInputStream(jar.getJarEntry("net/dries007/tfc/common/"+cl+".class"))) {
            new ClassReader(stream).accept(node,0);
        }
        return node;
    }

    static void target(String file) throws Exception {
        try (var jar = new JarFile(file)) {
            var spreading = read(jar,"blocks/crop/SpreadingCropBlock");
            var decaying = read(jar,"blockentities/DecayingBlockEntity");
            var growth = spreading.methods.stream().filter(m -> m.name.equals("postGrowthTick")).findFirst().orElseThrow();
            check(growth.desc.equals("(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;"
                    +"Lnet/minecraft/world/level/block/state/BlockState;Lnet/dries007/tfc/common/blockentities/CropBlockEntity;)V"),"growth arguments");
            int calls = 0;
            for (var i : growth.instructions) if (i instanceof MethodInsnNode call) {
                if (call.name.equals("setBlockAndUpdate")) check(calls++ == 0 && call.owner.equals("net/minecraft/world/level/Level")
                        && call.desc.equals("(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"),"placement");
                if (call.name.equals("setStack")) check(calls++ == 1 && call.owner.equals(decaying.name)
                        && call.desc.equals("(Lnet/minecraft/world/item/ItemStack;)V"),"perishable item");
            }
            check(calls == 2 && decaying.methods.stream().anyMatch(m -> m.name.equals("<init>"))
                    && decaying.methods.stream().anyMatch(m -> m.name.equals("getStack") && m.desc.equals("()Lnet/minecraft/world/item/ItemStack;"))
                    && decaying.methods.stream().anyMatch(m -> m.name.equals("setStack") && m.desc.equals("(Lnet/minecraft/world/item/ItemStack;)V")),
                    "decaying methods");
            System.out.println("PASS TFC JAR growth signature, single place then setStack, DecayingBlockEntity methods");
        }
    }

    static ChestBlockEntity sample(BlockPos pos) {
        return new ChestBlockEntity(pos,Blocks.CHEST.defaultBlockState());
    }

    static void data(ChestBlockEntity be,CompoundTag tag) {
        be.setComponents(DataComponentMap.builder().set(DataComponents.CUSTOM_DATA,CustomData.of(tag)).build());
    }

    static CompoundTag save(ChestBlockEntity be) {
        var image = be.saveWithoutMetadata(lookup);
        image.remove("NeoForgeData");
        return image;
    }

    static void save(Path path) throws Exception {
        var plant = sample(SITE);
        var fruit = sample(SITE.east());
        var other = new CompoundTag();
        other.putInt("other",7);
        data(plant,other);
        data(fruit,other);
        check(!PumpkinFruit.stamp(fruit,PLOT,WORLD) && PumpkinFruit.stamp(plant,PLOT,WORLD)
                && !PumpkinFruit.stamp(plant,PLOT,WORLD),"stem address and duplicate");
        var marker = SownStrip.marker(plant).getCompound(STEM);
        check(!PumpkinFruit.paired(marker,fruit),"unmarked neighbor");
        PumpkinFruit.bind(fruit,marker);
        check(PumpkinFruit.paired(marker,fruit),"joined");
        var image = new CompoundTag();
        image.put("Stem",save(plant));
        image.put("Fruit",save(fruit));
        NbtIo.writeCompressed(image,path);
        System.out.println("PASS JVM1 foreign neighbor rejected, repeated stamp denied, pair written without NeoForgeData");
    }

    static void load(Path path) throws Exception {
        var image = NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        var stem = sample(SITE);
        var fruit = sample(SITE.east());
        stem.loadWithComponents(image.getCompound("Stem"),lookup);
        fruit.loadWithComponents(image.getCompound("Fruit"),lookup);
        var plant = SownStrip.marker(stem).getCompound(STEM);
        check(PumpkinFruit.matches(plant,PLOT,WORLD) && PumpkinFruit.paired(plant,fruit)
                && SownStrip.marker(stem).getInt("other") == 7,"restored");
        for (String key : plant.getAllKeys()) {
            var bad = plant.copy();
            bad.remove(key);
            check(!PumpkinFruit.matches(bad,PLOT,WORLD),"missing "+key);
        }
        for (String key : List.of("Order","Town","Owner","Farmer")) {
            var bad = plant.copy();
            bad.putUUID(key,id(7));
            check(!PumpkinFruit.matches(bad,PLOT,WORLD),key);
        }
        check(!PumpkinFruit.matches(plant,PLOT.at(SITE.east().below()),WORLD)
                && !PumpkinFruit.matches(plant,PLOT,ResourceLocation.parse("minecraft:the_nether")),"wrong plot or world");
        var moved = sample(SITE.north());
        moved.loadWithComponents(image.getCompound("Fruit"),lookup);
        check(!PumpkinFruit.paired(plant,moved) && !PumpkinFruit.paired(plant,sample(SITE.east())),"moved or replaced fruit");
        var newStem = sample(SITE);
        check(PumpkinFruit.stamp(newStem,PLOT,WORLD),"replant");
        var fresh = SownStrip.marker(newStem).getCompound(STEM);
        PumpkinFruit.bind(fruit,fresh);
        check(!PumpkinFruit.paired(fresh,fruit) && PumpkinFruit.paired(plant,fruit),"new cycle cannot claim old fruit");
        PumpkinFruit.invalidate(fruit);
        check(!PumpkinFruit.paired(plant,fruit) && SownStrip.marker(fruit).getInt("other") == 7,"changed stack");
        var plain = sample(SITE.west());
        PumpkinFruit.bind(plain,plant);
        PumpkinFruit.invalidate(plain);
        check(!SownStrip.marker(plain).contains(FRUIT),"tag removal");
        System.out.println("PASS JVM2 component reload, missing/foreign tags, new stem, moved/replaced fruit and changed item rejected");
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("fruitSave")) target(args[2]);
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("fruitSave")) save(Path.of(args[1])); else load(Path.of(args[1]));
    }
}
