package frontier.devtest;

import com.google.gson.Gson;
import frontier.materials.Materials;
import frontier.materials.Materials.*;
import java.util.*;

public final class D0MaterialsTest {
    private static final String P="tfc:wood/planks/", O=P+"oak", B=P+"birch", M=P+"maple";
    static Materials matrix(boolean skins) {
        return new Materials(List.of(D0Project.read("/data/frontier/materials/matrix.json",Group[].class)),
                (tag,id)->skins || !id.startsWith("copycats:"));
    }
    static void check(String label, boolean ok) {
        if (!ok) throw new AssertionError(label);
        System.out.println("PASS "+label);
    }
    static void rejects(String label,Runnable action) {
        try { action.run(); throw new AssertionError(label); }
        catch (IllegalStateException|IllegalArgumentException expected) { check(label,true); }
    }
    static State plank(String id) { return new State(id,Map.of(),null); }
    static Pos pos(int i) { return new Pos(i,1,1); }
    public static void main(String[] args) {
        Materials m=matrix(false);
        var cells=new ArrayList<Cell>();
        for (int i=0;i<16;i++) cells.add(new Cell(pos(i),"wall",i<12?"main":"trim",plank(O)));
        var stock=Map.of(B,12,M,4);
        var rules=new Rules(Map.of("trim",M),Map.of(),Map.of(),Set.of());
        var exact=m.preview("wall",cells,rules,Map.of(),stock).confirm(stock);
        check("12 birch + 4 maple",exact.bill().equals(stock));
        Collections.reverse(cells);
        check("order",m.preview("wall",cells,rules,Map.of(),Map.of(M,4,B,12)).equals(exact));
        var built=Map.of(pos(12),plank(M),pos(13),plank(M),pos(14),plank(M));
        var rest=m.preview("wall",cells,rules,built,stock);
        check("3 fixed + 1",rest.bill().equals(Map.of(B,12,M,1)) &&
                rest.layout().stream().filter(Placement::keep).count()==3);
        var low=Map.of(B,30,M,3);
        var shortPlan=m.preview("wall",cells,rules,Map.of(),low);
        check("short 1 strict",shortPlan.shortage(low).equals(Map.of(M,1)));
        rejects("no reselection on confirm",()->exact.confirm(low));
        var trim=cells.subList(0,4);
        var start=Map.of(pos(12),plank(M));
        var thin=Map.of(B,50,M,2);
        check("no mixing started",m.preview("wall",trim,Rules.AUTO,start,thin).shortage(thin).equals(Map.of(M,1)));
        var allow=new Rules(Map.of(),Map.of(),Map.of(),Set.of("trim"));
        var mix=m.preview("wall",trim,allow,start,thin);
        check("mix consent",mix.bill().equals(Map.of(M,2,B,1)));
        var gson=new Gson();
        check("save",gson.fromJson(gson.toJson(mix),Plan.class).equals(mix));
        check("stock",m.preview("wall",trim,Rules.AUTO,Map.of(),Map.of(B,4,M,6)).bill().equals(Map.of(M,4)));
        check("tie",m.preview("wall",trim,Rules.AUTO,Map.of(),Map.of(M,6,B,6)).bill().equals(Map.of(B,4)));
        var prefer=new Rules(Map.of(),Map.of(),Map.of("trim",M),Set.of());
        check("project",m.preview("wall",trim,prefer,Map.of(),stock).bill().equals(Map.of(M,4)));
        var manual=new Rules(Map.of("trim",B),Map.of(O,M),Map.of("trim",M),Set.of());
        check("slot over source",m.preview("wall",trim,manual,Map.of(),stock).bill().equals(Map.of(B,4)));
        var contest=new ArrayList<Cell>();
        for(int i=0;i<16;i++) contest.add(new Cell(pos(i),"wall",i<4?"first":"second",plank(O)));
        var shared=m.preview("wall",contest,Rules.AUTO,Map.of(),stock);
        check("backtrack",shared.bill().equals(stock) && shared.layout().getFirst().state().id().equals(M));
        rejects("occupied",()->m.preview("wall",trim,Rules.AUTO,Map.of(pos(12),plank("minecraft:stone")),stock));
        for (var id : List.of("tfc:wood/chest/maple","tfc:wood/log/maple","tfc:wood/door/maple",M+"_stairs",M+"_slab"))
            rejects("shape "+id,()->m.preview("wall",trim,new Rules(Map.of("trim",id),Map.of(),Map.of(),Set.of()),Map.of(),stock));
        var skin=new Cell(pos(0),"trim","skin",new State("copycats:copycat_block",Map.of(),M));
        rejects("optional absent",()->m.preview("skin",List.of(skin),Rules.AUTO,Map.of(),stock));
        check("skin bill",matrix(true).preview("skin",List.of(skin),Rules.AUTO,Map.of(),stock).bill()
                .equals(Map.of("copycats:copycat_block",1,M,1)));
        for(int t=0;t<4;t++) {
            var cellsI=D0Project.cells(m,"I",t);
            var supply=new TreeMap<String,Integer>();
            cellsI.forEach(c->supply.put(c.source().id(),999));
            var a=m.preview("I",cellsI,Rules.AUTO,Map.of(),supply);
            var local=D0Project.read("/d0/local.json",Rules.class);
            var b=m.preview("I",cellsI,local,Map.of(),Map.of());
            check("turn "+t+" 170/168",a.layout().size()==170 && a.bill().values().stream().mapToInt(i->i).sum()==168);
            check("turn "+t+" state",b.layout().stream().allMatch(p->p.state().properties().equals(p.cell().source().properties())
                    && !p.state().id().contains("oak") && !p.state().id().contains("dacite")));
            var old=new HashMap<Pos,State>();
            b.layout().forEach(p->old.put(p.cell().pos(),p.state()));
            var next=m.preview("II",D0Project.cells(m,"II",t),Rules.AUTO,old,Map.of());
            check("turn "+t+" preserve 170",next.layout().stream().filter(Placement::keep).count()==170
                    && next.bill().values().stream().mapToInt(i->i).sum()==398);
            var beam=cellsI.stream().filter(c->c.source().id().contains("/log/")).findFirst().orElseThrow();
            rejects("bad axis "+t,()->m.preview("I",cellsI,Rules.AUTO,Map.of(beam.pos(),plank(beam.source().id())),stock));
        }
    }
}
