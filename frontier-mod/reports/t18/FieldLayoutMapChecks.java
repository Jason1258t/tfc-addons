package frontier.client;

import frontier.FieldLayout;
import java.util.List;
import net.minecraft.core.BlockPos;

import static frontier.FieldLayout.Design.*;

public final class FieldLayoutMapChecks {
    private static void check(boolean ok,String context) {
        if (!ok) throw new AssertionError(context);
    }
    public static void verify() {
        // Actual steps and coordinates from client 20261229-123728-6669, including the final move.
        var first=new BlockPos(20988,83,-11626);
        var lane=FieldLayoutMap.start(first.west()).at(first).cycle(-1);
        check(lane.plan.design()==DRILL,"lane");
        var dry=lane.cycle(-1).rotate().toggleWater();
        check(dry.plan.design()==INDUSTRIAL && dry.plan.dry() && dry.plan.turns()==1,"dry preview");
        var bed=dry.cycle(1).cycle(1).at(first.east()).plan;
        check(bed.code()==6 && bed.design()==BED && bed.beds().equals(List.of(first))
                && bed.paths().size()==8 && bed.paths().contains(first.east().north()),"one bed west of A");
        var map=FieldLayoutMap.start(first);
        for (int turn=0;turn<4;turn++,map=map.rotate()) {
            for (var preview:List.of(map,map.toggleWater())) {
                for (int by:new int[]{1,-1}) {
                    var cycle=preview;
                    for (int i=0;i<FieldLayout.Design.values().length;i++) cycle=cycle.cycle(by);
                    check(cycle.plan.equals(preview.plan),"full carousel "+by);
                }
                var drill=preview.cycle(-1);
                var moved=drill.at(first.east()).toggleWater().toggleWater();
                check(moved.cycle(1).plan.equals(preview.at(first.east()).plan),"move lane and toggle water");
                var reverse=moved.rotate();
                check(reverse.plan.heading()==moved.plan.heading().getOpposite(),"reverse drill");
                check(reverse.cycle(1).plan.turns()==(turn+2)%4,"one explicit reversal");
                check(reverse.rotate().cycle(1).plan.equals(preview.at(first.east()).plan),"two reversals");
            }
        }
        System.out.println("PASS west bed at 20988,83,-11626 after drill preview, four turns, both directions, dry and wet");
    }
}
