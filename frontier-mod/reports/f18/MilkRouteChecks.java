package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

final class MilkRouteChecks {
    static int checks;
    static void check(boolean value) {
        if (!value) throw new AssertionError("case "+checks);
        checks++;
    }
    static void reject(CompoundTag row) {
        try {MilkRoute.read(row);} catch (IllegalArgumentException | IllegalStateException expected) {checks++;return;}
        throw new AssertionError(row.toString());
    }
    static UUID id(int i) {return new UUID(18,i);}
    public static void main(String[] args) {
        var core=new BlockPos(2,100,3);
        var s=new CheeseJob.Staff(id(1),id(2),core,id(3),id(4),core.east());
        var a=core.north(3);
        var b=a.east(15);
        int routes=0;
        for (int cap:new int[]{10000,60000,180000,225000}) {
            for (int n:new int[]{2000,4000,10000,20000,30000}) for (boolean horse:new boolean[]{false,true}) {
                int choice=LandBook.milkChoice(n,horse);
                if (choice<0 || n>cap) continue;
                var from=new DairyDestination(id(5),a,cap);
                var to=n<10000?DairyDestination.BARREL:new DairyDestination(id(6),b,60000);
                int count=Math.max(1,n/10000);
                var team=horse?new MilkCart.Plan(s.owner(),a,b,id(7),id(8),Direction.NORTH,count):null;
                var r=new MilkRoute(s,a,from,cap,b,to,n<10000?0:60000-n,n,team);
                var row=r.save();
                check(r.equals(MilkRoute.read(row)) && r.count()==count && r.choice()==choice && r.portion()*count==n);
                check(r.uses(a) && r.uses(b) && r.uses(s.work()) && !r.uses(core));
                for (String key:row.getAllKeys()) {
                    var copy=row.copy();
                    copy.remove(key);
                    reject(copy);
                }
                for (var p:new BlockPos[]{core,b,s.work(),core.north(64)}) {
                    var copy=row.copy();
                    copy.putLong("Source",p.asLong());
                    reject(copy);
                }
                for (String key:new String[]{"Stock","Initial","Choice","Amount"}) {
                    var copy=row.copy();
                    copy.putInt(key,row.getInt(key)+1);
                    reject(copy);
                }
                var swap=row.copy();
                swap.put("To",row.getCompound("From").copy());
                reject(swap);
                if (horse) {
                    var same=row.copy();
                    same.putUUID("Horse",team.cart());
                    reject(same);
                    var side=row.copy();
                    side.putString("Side","UP");
                    reject(side);
                }
                routes++;
            }
        }
        check(routes==30);
        System.out.println("PASS milk routes="+routes+" checks="+checks);
    }
}
