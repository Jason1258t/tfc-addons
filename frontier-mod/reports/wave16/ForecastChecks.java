package frontier;

import static frontier.IrrigationForecast.*;
import static frontier.IrrigationForecast.Change.*;
import static frontier.WaterPlan.Layer.*;
import net.minecraft.core.BlockPos;

public final class ForecastChecks {
    private static int checked;
    private static void test(boolean ok) {
        if (!ok) throw new AssertionError("Forecast #"+checked);
        checked++;
    }
    public static void main(String[] args) {
        var p=new BlockPos(25,70,23);
        test(reaches(p.offset(4,0,-4),p));
        test(!reaches(p.east(5),p));
        test(reaches(p.offset(-2,-1,2),p));
        test(!reaches(p.offset(3,-1,0),p));
        test(!reaches(p.below(2),p));
        test(!reaches(p.above(),p));
        test(classify(false,false,true)==OUTSIDE);
        test(classify(true,true,true)==READY);
        test(classify(true,true,false)==HARM);
        test(classify(true,false,false)==UNSUITABLE);
        test(classify(true,false,true)==BENEFIT);
        for (var layer:WaterPlan.Layer.values()) for (int rain=0;rain<=100;rain++) {
            var wet=new WaterPlan.Cell(rain,layer,true,true,false);
            var dry=new WaterPlan.Cell(rain,layer,false,true,false);
            test(wet.moisture(layer,true)==wet.actual());
            test(dry.moisture(layer,true)==wet.actual());
            test(wet.actual()>=dry.actual() && wet.actual()<=100);
        }
        test(SOIL.moisture(30,true)==70);
        test(DRAIN.moisture(30,true)==35);
        test(CLAY.moisture(30,true)==100);
        System.out.println("Irrigation forecast MODEL PASS checks="+checked);
    }
}
