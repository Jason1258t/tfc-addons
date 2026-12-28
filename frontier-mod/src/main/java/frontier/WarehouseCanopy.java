package frontier;

import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import frontier.materials.Materials.Cell;
import frontier.materials.Materials.Pos;
import frontier.materials.Materials.State;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** A bill for the open shed within the existing v1 reservation. Never touches land or inventory. */
final class WarehouseCanopy {
    static final String VERSION="frontier:warehouse/canopy_v1";
    private static final String LOG="tfc:wood/log/", ROOF="tfc:wood/planks/", BIN="tfc:wood/chest/";
    private WarehouseCanopy() {}

    static List<Cell> drawing(BlockPos corner,Direction front) {
        var cells=new ArrayList<Cell>();
        var column=new State(LOG+"oak",Map.of("axis","y","branch_direction","none"),null);
        var roof=new State(ROOF+"oak",Map.of(),null);
        var chest=new State(BIN+"oak",Map.of("facing",front.getSerializedName(),"waterlogged","false","type","single"),null);
        for (int d=0;d<5;d++) for (int x=0;x<5;x++) {
            var p=WarehousePlan.at(corner,front,x,0,d).subtract(corner);
            if ((x==0 || x==4) && (d==0 || d==4))
                for (int y=0;y<3;y++) cells.add(new Cell(new Pos(p.getX(),y,p.getZ()),"frame","posts",column));
            if (d==3 && (x==1 || x==3))
                cells.add(new Cell(new Pos(p.getX(),0,p.getZ()),"storage","bins",chest));
            cells.add(new Cell(new Pos(p.getX(),3,p.getZ()),"roof","cover",roof));
        }
        return List.copyOf(cells);
    }

    private static int missing(Map<String,Integer> stock,String wood) {
        return Math.max(0,12-stock.getOrDefault(LOG+wood,0))+Math.max(0,25-stock.getOrDefault(ROOF+wood,0))
                +Math.max(0,2-stock.getOrDefault(BIN+wood,0));
    }

    static String choose(List<String> available,Map<String,Integer> stock,String held) {
        if (held.startsWith(LOG)) {
            var wood=held.substring(LOG.length());
            if (!available.contains(wood)) throw new IllegalArgumentException("Для выбранного бревна нет полной палитры");
            return wood;
        }
        return available.stream().min(Comparator.<String>comparingInt(s->missing(stock,s))
                .thenComparing(s->!s.equals("oak")).thenComparing(s->s))
                .orElseThrow(()->new IllegalStateException("Нет полной палитры для навеса"));
    }

    static Materials.Plan plan(Materials matrix,BlockPos corner,Direction front,String wood,
                               Map<String,Integer> stock,Map<Pos,State> built) {
        var fixed=Map.of("posts",LOG+wood,"cover",ROOF+wood,"bins",BIN+wood);
        var rules=new Materials.Rules(fixed,Map.of(),Map.of(),Set.of());
        return matrix.preview(VERSION,drawing(corner,front),rules,built,stock);
    }

    private static String plain(ItemStack stack) {
        return stack.isEmpty() || !stack.getComponentsPatch().isEmpty() ? ""
                : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    static void describe(ServerPlayer actor,BlockPos corner,Direction front,String fixed,CompoundTag out) {
        try {
            var matrix=BlockPalette.load(actor.serverLevel());
            var logs=matrix.group(LOG+"oak");
            var boards=matrix.group(ROOF+"oak");
            var bins=matrix.group(BIN+"oak");
            var available=logs.ids().stream().filter(s->s.startsWith(LOG) && BlockPalette.member(logs.tag(),s))
                    .map(s->s.substring(LOG.length()))
                    .filter(s->boards.ids().contains(ROOF+s) && BlockPalette.member(boards.tag(),ROOF+s)
                            && bins.ids().contains(BIN+s) && BlockPalette.member(bins.tag(),BIN+s)).toList();
            var stock=new HashMap<String,Integer>();
            for (var item:actor.getInventory().items) {
                var id=plain(item);
                if (!id.isEmpty()) stock.merge(id,item.getCount(),Integer::sum);
            }
            var sample=actor.getOffhandItem();
            var selected=plain(sample);
            if (!selected.isEmpty()) stock.merge(selected,sample.getCount(),Integer::sum);
            var wood=fixed==null?choose(available,stock,selected):fixed;
            Territory.require(available.contains(wood),"Порода недоступна в этой сборке");
            var plan=plan(matrix,corner,front,wood,stock,Map.of());
            for (var p:plan.layout()) {
                var from=BlockPalette.state(p.cell().source());
                var to=BlockPalette.state(p.state());
                if (!BlockPalette.compatible(from,to)) throw new IllegalArgumentException("Несовместимая форма блока");
            }
            var need=plan.shortage(stock);
            out.putString("Wood",BlockPalette.block(LOG+wood).getName().getString());
            out.putString("WoodKey",BlockPalette.block(LOG+wood).getDescriptionId());
            out.putString("Bill","12 брёвен · 25 досок · 2 сундука");
            out.putString("Shortage",fixed!=null?"Ведомость учитывает установленные блоки на площадке":
                    need.isEmpty()?"Всё при себе · без списания":
                    "Не хватает · "+need.getOrDefault(LOG+wood,0)+" / "+need.getOrDefault(ROOF+wood,0)
                            +" / "+need.getOrDefault(BIN+wood,0));
            out.putString("Drawing",VERSION);
            out.putString("WoodId",wood);
        } catch (IllegalArgumentException|IllegalStateException|NullPointerException unavailable) {
            out.putString("Bill","Сверьте образец бревна и палитру навеса");
        }
    }
}
