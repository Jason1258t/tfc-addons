package frontier;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import static frontier.MilkVatLayout.Part.*;

final class MilkVatChecks {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static final BlockPos BASE=new BlockPos(-17,68,31);
    private static MilkVatLayout inspect(Map<BlockPos,MilkVatLayout.Part> world,BlockPos tap) {
        return MilkVatLayout.scan(tap,p->world.getOrDefault(p,OTHER));
    }
    private static void denied(Map<BlockPos,MilkVatLayout.Part> world,BlockPos tap) {
        check(inspect(world,tap).equals(MilkVatLayout.NONE));
    }
    public static void main(String[] args) {
        int ok=0,bad=0;
        for (int w=1;w<=4;w++) for (int d=1;d<=4;d++) for (int h=1;h<=6;h++) {
            var blocks=new HashMap<BlockPos,MilkVatLayout.Part>();
            for (var p:BlockPos.betweenClosed(BASE,BASE.offset(w-1,h-1,d-1))) blocks.put(p.immutable(),SECTION);
            for (var tap:blocks.keySet()) {
                blocks.put(tap,TAP);
                int capacity=switch (w*100+d*10+h) {
                    case 112 -> 10000;
                    case 223 -> 60000;
                    case 334 -> 180000;
                    case 335 -> 225000;
                    default -> 0;
                };
                int x=tap.getX()-BASE.getX(),z=tap.getZ()-BASE.getZ();
                if (capacity==0 || tap.getY()!=BASE.getY() || x!=0 && x!=w-1 || z!=0 && z!=d-1) {
                    denied(blocks,tap);
                    bad++;
                } else {
                    var result=inspect(blocks,tap);
                    check(result.capacity()==capacity && result.sections().equals(blocks.keySet()));
                    for (var other:blocks.keySet()) {
                        var old=blocks.put(other,UNLOADED);
                        denied(blocks,tap);
                        blocks.put(other,OTHER);
                        denied(blocks,tap);
                        if (!other.equals(tap)) {
                            blocks.put(other,TAP);
                            denied(blocks,tap);
                            denied(blocks,other);
                        }
                        blocks.put(other,old);
                    }
                    var edge=new HashMap<>(blocks);
                    edge.put(BASE.west(),UNLOADED);
                    denied(edge,tap);
                    edge.put(BASE.west(),SECTION);
                    denied(edge,tap);
                    edge.put(BASE.west(),TAP);
                    denied(edge,tap);
                    edge.remove(BASE.west());
                    edge.put(BASE.west().north(),TAP);
                    check(inspect(edge,tap).equals(result));
                    ok++;
                }
                blocks.put(tap,SECTION);
            }
        }
        int[] reads={0};
        check(MilkVatLayout.scan(BASE,p->{
            if (++reads[0]>271) throw new AssertionError("unbounded search");
            return p.equals(BASE)?TAP:SECTION;
        }).equals(MilkVatLayout.NONE));
        check(ok==13 && bad==2087);
        System.out.println("PASS milk vats 13 valid corners, 2087 invalid, holes, second taps, missing chunks and bounds");
    }
}
