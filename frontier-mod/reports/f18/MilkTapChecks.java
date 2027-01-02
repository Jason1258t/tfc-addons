package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

/** Actual feet and tap from 160740-57f5. Eye heights are varied, not asserted as saved entity data. */
final class MilkTapChecks {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static boolean hit(BlockPos pos,Vec3 eye,Vec3 end) {
        return Shapes.block().clip(eye,end,pos)!=null;
    }

    public static void main(String[] args) {
        var tap=new BlockPos(1617,200,1613);
        var centre=Vec3.atCenterOf(tap);
        var saved=new Vec3(1617.7978891341504,200,1612.699999988079);
        int rays=0;
        for (double height:new double[]{1.5,1.62,1.8}) {
            var eye=saved.add(0,height,0);
            check(hit(tap.above(),eye,centre));
            var aim=MilkVatLayout.tapAim(tap,eye);
            check(!hit(tap.above(),eye,aim) && hit(tap,eye,aim));
            for (var side:Direction.Plane.HORIZONTAL) {
                for (double gap:new double[]{0.3,0.5,0.8,1.4}) {
                    for (double lateral:new double[]{-0.31,0,0.31}) {
                        var origin=centre.relative(side,0.5+gap).relative(side.getClockWise(),lateral).add(0,height-0.5,0);
                        var target=MilkVatLayout.tapAim(tap,origin);
                        check(!hit(tap.above(),origin,target) && hit(tap,origin,target));
                        if (gap>1) check(hit(tap.relative(side),origin,target));
                        rays++;
                    }
                }
            }
        }
        System.out.println("PASS milk tap saved=3 sides=4 rays="+rays+" upper=clear wall=blocked");
    }
}
