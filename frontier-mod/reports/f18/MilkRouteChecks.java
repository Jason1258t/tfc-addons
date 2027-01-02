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
    static void parking(BlockPos core,MilkCart.Plan team,DairyDestination source) {
        var tag=new MilkCart(id(10),team).save();
        tag.putString("Phase","HOME");
        var items=new net.minecraft.nbt.ListTag();
        for (int i=0;i<team.count();i++) {
            var item=new CompoundTag();
            item.putString("id","tfc:wood/barrel/oak");
            item.putInt("count",1);
            var patch=new CompoundTag();
            patch.putInt("minecraft:max_stack_size",1);
            var barrel=new CompoundTag();
            barrel.putLong("sealedTick",7056000L+i);
            barrel.put("fluid",new CompoundTag());
            var slots=new net.minecraft.nbt.ListTag();
            slots.add(new CompoundTag());
            barrel.put("items",slots);
            patch.put("tfc:barrel",barrel);
            item.put("components",patch);
            items.add(item);
        }
        tag.put("Items",items);
        var place=new MilkParking(id(11),core,source,MilkCart.read(tag));
        var book=new MilkRun(null);
        var old=book.save(new CompoundTag(),null);
        old.remove("Stands");
        check(!MilkRun.load(old,null).quarantined());
        book.stands.put(team.tap(),place);
        var saved=book.save(new CompoundTag(),null);
        var restored=MilkRun.load(saved.copy(),null);
        check(!restored.quarantined() && restored.stands.size()==1
                && restored.stands.get(team.tap()).cart().plan().equals(team)
                && restored.save(new CompoundTag(),null).equals(saved));
        for (int i=0;i<5;i++) {
            var bad=saved.copy();
            var places=bad.getList("Stands",10);
            var first=places.getCompound(0);
            switch (i) {
                case 0 -> places.add(first.copy());
                case 1 -> first.getCompound("From").putLong("Low",core.asLong());
                case 2 -> first.getCompound("Cart").getList("Items",10).remove(0);
                case 3 -> first.getCompound("Cart").putString("Phase","BACK");
                case 4 -> first.remove("Core");
            }
            var invalid=MilkRun.load(bad.copy(),null);
            check(invalid.quarantined() && invalid.save(new CompoundTag(),null).equals(bad));
        }
    }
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
        for (int n=1;n<=3;n++) parking(core,new MilkCart.Plan(s.owner(),a,b,id(7),id(8),Direction.NORTH,n),
                new DairyDestination(id(5),a,60000));
        System.out.println("PASS milk routes="+routes+" checks="+checks);
    }
}
