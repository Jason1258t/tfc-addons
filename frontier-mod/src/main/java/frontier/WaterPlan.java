package frontier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Every bed must be in range. Match deficient beds to actual units of stock, allowing reassignment. */
final class WaterPlan {
    static final int LIMIT = 36;
    enum Layer {
        DRAIN, SOIL, CLAY;
        int moisture(int rain, boolean wet) {
            int value = rain + (wet ? 40 : 0);
            return Math.min(100, switch (this) {
                case DRAIN -> value / 2;
                case SOIL -> value;
                case CLAY -> value * 2;
            });
        }
    }

    record Cell(int rain, Layer current, boolean wet, boolean inReach, boolean editable) {
        int moisture(Layer layer, boolean channel) {
            return layer.moisture(rain,wet || channel && inReach);
        }
        int actual() { return moisture(current,false); }
    }
    record Design(List<Layer> layers, boolean water, int edits) {}

    // A fitted valve can serve an existing dry bed without excavating the soil.
    // This is a forecast only. The site stays pending until TFC reports actual moisture.
    static int doses(List<Cell> beds,int low,int high) {
        int n=0;
        for (var bed:beds) {
            if (within(bed.actual(),low,high)) continue;
            if (!within(bed.moisture(bed.current,true),low,high)) return -1;
            n++;
        }
        return n;
    }

    static boolean within(int value,int min,int max) {
        return value>=min && value<=max;
    }

    static Design solve(List<Cell> cells, int min, int max, int[] stock, boolean allowWater) {
        if (min < 0 || min > max || max > 100 || cells.isEmpty() || cells.size() > LIMIT)
            throw new IllegalArgumentException("Проверьте площадь поля и границы влажности от 0 до 100");
        var dry=match(cells,min,max,stock,false);
        if (!allowWater || dry!=null && dry.edits()<=2) return dry;
        var fed=match(cells,min,max,stock,true);
        return dry==null || fed!=null && fed.edits()<dry.edits() ? fed : dry;
    }

    private static Design match(List<Cell> cells,int min,int max,int[] stock,boolean water) {
        var units=new ArrayList<Layer>();
        for (var layer:Layer.values())
            for (int j=0;j<Math.min(cells.size(),stock[layer.ordinal()]);j++) units.add(layer);
        int[] usedBy=new int[units.size()];
        Arrays.fill(usedBy,-1);
        var chosen=new Layer[cells.size()];
        int cost=water?2:0;
        for (int i=0;i<cells.size();i++) {
            var c=cells.get(i);
            if (within(c.moisture(c.current,water),min,max)) {
                chosen[i]=c.current;
                continue;
            }
            if (!c.editable || !allocate(i,cells,min,max,water,units,usedBy,new boolean[units.size()])) return null;
            cost++;
        }
        for (int j=0;j<usedBy.length;j++) if (usedBy[j]>=0) chosen[usedBy[j]]=units.get(j);
        return new Design(List.of(chosen),water,cost);
    }

    // Re-route an earlier assignment if a later bed needs the only remaining compatible material.
    private static boolean allocate(int i,List<Cell> cells,int min,int max,boolean water,
                                    List<Layer> units,int[] usedBy,boolean[] visited) {
        for (int j=0;j<usedBy.length;j++) {
            if (visited[j] || !within(cells.get(i).moisture(units.get(j),water),min,max)) continue;
            visited[j]=true;
            if (usedBy[j]<0 || allocate(usedBy[j],cells,min,max,water,units,usedBy,visited)) {
                usedBy[j]=i;
                return true;
            }
        }
        return false;
    }
}
