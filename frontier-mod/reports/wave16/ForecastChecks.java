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
        var soil=new WaterPlan.Cell(30,SOIL,false,true,false);
        var fed=new WaterPlan.Cell(30,SOIL,true,true,false);
        var far=new WaterPlan.Cell(30,SOIL,false,false,false);
        test(WaterPlan.doses(java.util.List.of(soil,fed),60,70)==1);
        test(WaterPlan.doses(java.util.List.of(soil,far),60,70)==-1);
        test(WaterPlan.doses(java.util.List.of(soil),55,65)==-1);
        test(WaterPlan.doses(java.util.List.of(soil),20,60)==0);
        long[] times={};
        for (int i=0;i<20;i++) times=FieldMoisture.append(times,i*6000L);
        test(times.length==16 && !FieldMoisture.covers(times,23999));
        test(FieldMoisture.covers(times,24000) && FieldMoisture.covers(times,119999));
        test(!FieldMoisture.covers(times,120000));
        test(!FieldMoisture.covers(new long[]{10,20},42));
        test(!FieldMoisture.covers(new long[]{Long.MAX_VALUE},Long.MAX_VALUE));
        test(!FieldMoisture.covers(new long[]{6000},5999));
        try {
            FieldMoisture.append(times,119999);
            throw new AssertionError("duplicate dose");
        } catch (IllegalStateException overlap) { checked++; }
        System.out.println("Irrigation forecast MODEL PASS checks="+checked);
    }
}
