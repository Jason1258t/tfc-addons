package frontier.devtest;

import frontier.materials.Materials;
import frontier.materials.Materials.*;
import java.util.*;

/** Matrix-level tests. No claim about Minecraft registration or survival. */
public final class Variants {
    static void require(boolean value,String what) {
        if (!value) throw new AssertionError(what);
    }
    public static void main(String[] args) {
        var groups=List.of(D0Project.read("/data/frontier/materials/matrix.json",Group[].class));
        var m=new Materials(groups,(tag,id)->true);
        int examples=0;
        for (var group:groups) {
            var cells=new ArrayList<Cell>();
            var id=group.ids().getFirst();
            String fill=group.fill().isEmpty()?null:group.fill().getFirst();
            for (int i=0;i<(group.shape().equals("door")?2:1);i++) {
                Map<String,String> attrs=switch(group.shape()) {
                    case "door" -> Map.of("half",i==0?"lower":"upper","facing","south","hinge","left");
                    case "beam" -> Map.of("axis","z","branch_direction","none");
                    case "chest" -> Map.of("type","single","facing","north");
                    default -> group.shape().endsWith("stairs")?Map.of("half","bottom","facing","east")
                            :group.shape().endsWith("slab")?Map.of("type","double"):Map.of();
                };
                cells.add(new Cell(new Pos(0,i,0),group.roles().getFirst(),"sample",new State(id,attrs,fill)));
            }
            for (var choice:group.ids()) {
                var rules=new Rules(Map.of("sample",choice),Map.of(),Map.of(),Set.of());
                var bill=new TreeMap<String,Integer>();
                bill.put(choice,group.shape().endsWith("slab")?2:1);
                if (fill!=null) bill.put(fill,1);
                var result=m.preview("test",cells,rules,Map.of(),bill).confirm(bill);
                require(result.bill().equals(bill),choice);
                for (var place:result.layout()) {
                    require(place.state().id().equals(choice),choice);
                    require(place.state().properties().equals(place.cell().source().properties()),choice);
                }
                examples++;
            }
        }
        System.out.println("PASS "+groups.size()+" groups, "+examples+" concrete choices");
        int rotations=0;
        for (int turn=0;turn<4;turn++) {
            var cells=D0Project.cells(m,"I",turn);
            for (String wood:m.group("tfc:wood/planks/oak").ids()) {
                for (String stone:m.group("tfc:rock/cobble/dacite").ids()) {
                    String species=wood.substring(wood.lastIndexOf('/')+1);
                    var stock=new TreeMap<String,Integer>();
                    for (var c:cells) if (!"upper".equals(c.source().properties().get("half"))) {
                        var id=c.source().id().replace("/oak","/"+species).replace("tfc:rock/cobble/dacite",stone);
                        stock.merge(id,1,Integer::sum);
                    }
                    var result=m.preview("test-I",cells,Rules.AUTO,Map.of(),stock).confirm(stock);
                    require(result.bill().equals(stock),wood+" "+stone);
                    rotations++;
                }
            }
        }
        System.out.println("PASS "+rotations+" automatic I plans (20 woods x 21 rocks x 4 rotations)");
    }
}
