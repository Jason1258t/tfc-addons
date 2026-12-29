package frontier;

import static frontier.KitchenOven.Step.*;
import static frontier.KitchenOven.*;

public final class OvenChecks {
    private static int count;
    private static void test(boolean ok) {
        if (!ok) throw new AssertionError("case "+count);
        count++;
    }
    public static void main(String[] args) {
        for (int mask=0;mask<64;mask++) {
            boolean sole=(mask&1)!=0,done=(mask&2)!=0,wall=(mask&4)!=0,cached=(mask&8)!=0;
            boolean burning=(mask&16)!=0,lit=(mask&32)!=0;
            for (float item:new float[]{0,364,399.99f,400,728}) for (float fuel:new float[]{399,400,728,799,800}) {
                var step=decide(sole,done,wall,cached,400,fuel,burning?1:0,lit,item);
                if (!sole || burning!=lit) test(step==CHECK);
                else if (done) test(step==TAKE);
                else if (wall!=cached) test(step==WAIT);
                else if (fuel<(wall?400:800)) test(step==INSULATE);
                else test(step==(!lit && item<400?FUEL:WAIT));
            }
        }
        for (float bad:new float[]{Float.POSITIVE_INFINITY,Float.NaN,-1}) {
            test(decide(true,false,true,true,bad,728,0,false,0)==CHECK);
            test(decide(true,false,true,true,400,bad,0,false,0)==CHECK);
            test(decide(true,false,true,true,400,728,0,false,bad)==CHECK);
        }
        test(transition(30,31,0,400f,400));
        test(!transition(30,30,0,400f,400));
        test(!transition(30,32,0,400f,400));
        test(!transition(-1,0,0,400f,400));
        test(!transition(30,31,0,399f,400));
        test(!transition(30,31,1,400f,400));
        test(transition(30,31,0,null,400));
        test(!transition(30,32,0,null,400));
        test(!transition(30,31,1,null,400));
        var raw=new net.minecraft.nbt.CompoundTag();
        var components=new net.minecraft.nbt.CompoundTag();
        var food=new net.minecraft.nbt.CompoundTag();
        var filling=new net.minecraft.nbt.CompoundTag();
        test(!sameFood(raw,raw));
        raw.put("components",components);
        components.put("tfc:food",food);
        food.put("food",filling);
        filling.putFloat("dairy",.85f);
        var cooked=raw.copy();
        cooked.getCompound("components").getCompound("tfc:food").putLong("creation_date",7056000);
        test(sameFood(raw,cooked));
        filling.putFloat("dairy",.45f);
        test(!sameFood(raw,cooked));
        System.out.println("Oven checks "+count);
    }
}
