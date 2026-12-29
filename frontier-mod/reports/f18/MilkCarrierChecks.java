package frontier;

import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;

/** This process has no modded registries. Exercise the real TFC barrel codec using vanilla water only. */
final class MilkCarrierChecks {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var ops=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).createSerializationContext(NbtOps.INSTANCE);
        var allowed=new ArrayList<Integer>();
        for (int n=-1;n<=12001;n++) if (MilkCarrier.portion(n)) allowed.add(n);
        check(allowed.equals(List.of(2000,4000,6000,8000,10000)));
        for (var item:List.of(ItemStack.EMPTY,new ItemStack(Items.BARREL),new ItemStack(Items.MILK_BUCKET))) {
            check(!MilkCarrier.empty(item) && MilkCarrier.amount(item)==0 && !MilkCarrier.loaded(item,0));
            for (int n:allowed) check(!MilkCarrier.loaded(item,n));
        }
        var dir=System.getenv().getOrDefault("MODS",System.getProperty("user.home")+"/.cache/tfc-plans/pack/mods");
        var jar=Path.of(dir,"TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar");
        try (var zip=new ZipFile(jar.toFile());
             var loader=new URLClassLoader(new URL[]{jar.toUri().toURL()},MilkCarrierChecks.class.getClassLoader())) {
            String name="net.dries007.tfc.common.component.block.";
            check(IFluidHandlerItem.class.isAssignableFrom(loader.loadClass(name+"Barrel")));
            var component=loader.loadClass(name+"BarrelComponent");
            var codec=(Codec<Object>)component.getField("CODEC").get(null);
            var constructor=component.getConstructor(List.class,FluidStack.class,long.class,long.class);
            allowed.add(0);
            for (int n:allowed) for (int slots:List.of(1,3)) {
                Object barrel=constructor.newInstance(Collections.nCopies(slots,ItemStack.EMPTY),
                        n==0?FluidStack.EMPTY:new FluidStack(Fluids.WATER,n),7056000L,-1L);
                var image=(CompoundTag)codec.encodeStart(ops,barrel).getOrThrow();
                check(image.getLong("sealedTick")==7056000L && !image.contains("recipeTick")
                        && image.getList("items",10).size()==slots && image.getCompound("fluid").getInt("amount")==n);
                if (n==0) check(image.contains("fluid",10) && image.getCompound("fluid").isEmpty());
                var restored=codec.parse(ops,image).getOrThrow();
                check(codec.encodeStart(ops,restored).getOrThrow().equals(image));
            }
            var json=zip.getEntry("data/tfc/recipe/crafting/wood/barrel/oak.json");
            var recipe=JsonParser.parseReader(new InputStreamReader(zip.getInputStream(json))).getAsJsonObject();
            check(recipe.getAsJsonArray("pattern").toString().equals("[\"L L\",\"L L\",\"LLL\"]")
                    && recipe.getAsJsonObject("key").getAsJsonObject("L").get("item").getAsString().equals("tfc:wood/lumber/oak")
                    && recipe.getAsJsonObject("result").get("id").getAsString().equals("tfc:wood/barrel/oak"));
        }
        System.out.println("PASS carrier amounts, wrong items, TFC 4.2.9 barrel codec x12 and oak recipe");
    }
}
