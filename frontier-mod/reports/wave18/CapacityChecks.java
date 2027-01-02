package frontier;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.zip.ZipFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Real vanilla stacks in an offline NeoForge JVM, plus the 4.2.9 jar tag for the TFC ids. */
public final class CapacityChecks {
    private static int checks;
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static void refused(Runnable action,String reason) {
        try {
            action.run();
            throw new AssertionError("accepted "+reason);
        } catch (IllegalArgumentException ex) {
            check(ex.getMessage().contains(reason),"wrong reason "+ex.getMessage());
        }
    }

    private static List<BlockPos> beds(int first,int count) {
        return IntStream.range(first,first+count).mapToObj(i->new BlockPos(i%12,99,i/12)).toList();
    }

    private static void tools() {
        var chest=new SimpleContainer(27);
        chest.setItem(0,new ItemStack(Items.NETHERITE_HOE));
        chest.setItem(1,new ItemStack(Items.DIAMOND_HOE));
        chest.setItem(2,new ItemStack(Items.IRON_SHOVEL));
        chest.setItem(3,new ItemStack(Items.WHEAT_SEEDS,64));
        var empty=FieldCapacity.quote(chest,List.of(beds(0,4)),beds(4,4));
        check(empty.bedLimit()==8 && empty.careLimit()==36 && empty.tool().isEmpty() && empty.durability()==0,
                "stock slots or shovel counted");
        check(empty.total()==8 && empty.allowed(),"bare hands eight");
        empty.require();
        var area=FieldCapacity.quote(chest,List.of(beds(0,8)),beds(8,28));
        check(area.beds()==8 && area.added()==28 && area.careAllowed() && !area.allowed(),"watering only");
        area.requireCare();
        refused(area::require,"посева");
        refused(FieldCapacity.quote(chest,List.of(beds(0,36)),beds(36,1))::requireCare,"ухода");
        var hoe=new ItemStack(Items.STONE_HOE);
        hoe.setDamageValue(hoe.getMaxDamage()-1);
        chest.setItem(4,hoe);
        var before=hoe.copy();
        var last=FieldCapacity.quote(chest,List.of(beds(0,8)),beds(8,8));
        check(last.bedLimit()==16 && last.durability()==1 && last.allowed(),"last use");
        check(last.tool().equals("minecraft:stone_hoe") && ItemStack.matches(before,chest.getItem(4)),"inspection wore hoe");
        chest.setItem(5,new ItemStack(Items.IRON_HOE));
        var multiple=FieldCapacity.quote(chest,List.of(beds(0,8)),beds(8,9));
        check(!multiple.allowed() && multiple.tool().equals("minecraft:iron_hoe") && multiple.bedLimit()==16,
                "two hoes stacked or wrong tie");
        chest.removeItemNoUpdate(5);
        check(FieldCapacity.quote(chest,List.of(beds(0,8)),beds(8,8)).equals(last),"changed old quote");
        hoe.setDamageValue(hoe.getMaxDamage());
        check(!FieldCapacity.quote(chest,List.of(beds(0,8)),beds(8,8)).allowed(),"broken hoe");
        chest.setItem(6,new ItemStack(Items.WOODEN_HOE));
        chest.getItem(6).grow(1);
        check(FieldCapacity.quote(chest,List.of(),List.of()).bedLimit()==8,"invalid tool stack");
    }

    private static void assignment() {
        var chest=new SimpleContainer(27);
        var fields=new ArrayList<List<BlockPos>>();
        for (int i=0;i<8;i++) fields.add(beds(i,1));
        var duplicate=new BlockPos.MutableBlockPos(1,99,0);
        var initial=FieldCapacity.quote(chest,fields,List.of(duplicate,duplicate));
        check(initial.fields()==8 && initial.beds()==8 && initial.added()==0 && initial.allowed(),"duplicate load");
        duplicate.set(8,99,0);
        var extra=FieldCapacity.quote(chest,fields,List.of(duplicate,duplicate));
        check(extra.added()==1 && !extra.allowed() && initial.allowed(),"new bed counted incorrectly");
        fields.removeLast();
        var replaced=FieldCapacity.quote(chest,fields,List.of(duplicate));
        check(replaced.allowed() && replaced.total()==8,"replacement counted twice");
        var mixed=FieldCapacity.quote(chest,List.of(beds(0,5),beds(3,5),List.of()),beds(6,5));
        check(mixed.fields()==2 && mixed.beds()==8 && mixed.added()==3 && mixed.total()==11,"overlap");
        check(mixed.summary().contains("посев до 8") && mixed.summary().contains("уход до 36"),"missing limits");
    }

    private static void pack(String jar) throws Exception {
        var expected=new HashMap<String,Integer>();
        for (String kind:List.of("igneous_intrusive","igneous_extrusive","sedimentary","metamorphic"))
            expected.put("tfc:stone/hoe/"+kind,16);
        expected.put("tfc:obsidian_hoe",16);
        expected.put("tfc:metal/hoe/copper",36);
        for (String kind:List.of("bronze","black_bronze","bismuth_bronze")) expected.put("tfc:metal/hoe/"+kind,72);
        expected.put("tfc:metal/hoe/wrought_iron",108);
        for (String kind:List.of("steel","black_steel","red_steel","blue_steel")) expected.put("tfc:metal/hoe/"+kind,144);
        try (var zip=new ZipFile(jar);
             var in=new InputStreamReader(zip.getInputStream(zip.getEntry("data/minecraft/tags/item/hoes.json")),StandardCharsets.UTF_8)) {
            for (var entry:JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("values")) {
                String id=entry.getAsString();
                int limit=FieldCapacity.limit(id);
                check(Integer.valueOf(limit).equals(expected.remove(id)),"unexpected tool "+id);
                var edge=new FieldCapacity.Quote(2,limit-1,1,limit,1,id);
                edge.require();
                edge.requireCare();
                check(edge.allowed() && edge.careLimit()==Math.max(36,limit),"edge "+id);
                refused(new FieldCapacity.Quote(2,limit,1,limit,1,id)::require,"посева");
                refused(new FieldCapacity.Quote(2,edge.careLimit(),1,limit,1,id)::requireCare,"ухода");
            }
        }
        check(expected.isEmpty(),"missing TFC tools "+expected);
        check(FieldCapacity.limit("other:metal/hoe/red_steel")==16 && FieldCapacity.limit("tfc:metal/hoe/steel_fake")==16,
                "forged tier name");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        tools();
        assignment();
        pack(args[0]);
        System.out.println("FIELD CAPACITY PASS checks="+checks+" tfcTag=14 tiers=8,16,36,72,108,144 wear=unchanged");
    }
}
