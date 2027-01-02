package frontier;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Serialized order validation only. The real ingredients and barrel are checked by stand probes. */
final class CheeseChecks {
    static RegistryAccess lookup;
    static UUID id(int number) { return new UUID(18,number); }
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static CompoundTag row(int n,String phase,int count) {
        var tag=new CompoundTag();
        tag.putUUID("Order",id(100+n));
        tag.putUUID("Worker",id(n));
        tag.putUUID("Vacancy",id(20+n));
        tag.putUUID("Owner",id(40));
        tag.putUUID("Town",id(41));
        tag.putLong("Core",new BlockPos(10,55,10).asLong());
        tag.putLong("Work",new BlockPos(10,55,n).asLong());
        tag.putLong("Barrel",new BlockPos(12,55,n).asLong());
        tag.putString("Phase",phase);
        tag.putInt("Count",count);
        tag.putBoolean("WithCloth",true);
        return tag;
    }
    static CompoundTag file(CompoundTag... rows) {
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var list=new ListTag();
        for (var r:rows) list.add(r);
        root.put("Batches",list);
        return root;
    }
    static void reject(CompoundTag... rows) {
        var root=file(rows);
        var j=CheeseJob.load(root.copy(),lookup);
        check(j.quarantined() && !j.isDirty() && root.equals(j.save(new CompoundTag(),lookup)));
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        for (int count:List.of(1,2)) {
            for (var name:List.of("PICKUP","WAIT","FINISH","CURDS","DONE","HELD")) {
                var a=row(1,name,count);
                if (name.equals("HELD")) a.put("Cargo",new ItemStack(Items.STICK,2).save(lookup));
                if (name.equals("DONE")) {a.putLong("Created",7056000); a.putBoolean("Spoiled",true);}
                var b=row(2,"WAIT",3-count);
                var before=file(a,b);
                for (int i=0;i<3;i++) {
                    var jobs=CheeseJob.load(before.copy(),lookup);
                    check(!jobs.quarantined() && jobs.latest(id(1)).phase().name().equals(name)
                            && jobs.latest(id(2)).plan.count()==3-count
                            && before.equals(jobs.save(new CompoundTag(),lookup)));
                }
            }
        }
        var old=row(1,"WAIT",2);
        old.remove("WithCloth");
        var migrated=CheeseJob.load(file(old),lookup);
        check(!migrated.quarantined() && !migrated.save(new CompoundTag(),lookup)
                .getList("Batches",10).getCompound(0).getBoolean("WithCloth"));
        old.putString("Phase","FINISH");
        reject(old);
        for (var stage:List.of("SEAL","CLOTH","DELIVER")) {
            var broken=row(1,stage,2);
            reject(broken);
            broken.put("Cargo",new ItemStack(Items.STICK,4).save(lookup));
            reject(broken);
        }
        var a=row(1,"PICKUP",1);
        for (var key:List.of("Worker","Order","Barrel")) {
            var b=row(2,"WAIT",2);
            b.put(key,a.get(key));
            reject(a,b);
        }
        for (int count:List.of(-1,0,3,2000)) reject(row(1,"PICKUP",count));
        a.putLong("Created",7056000);
        reject(a);
        System.out.println("PASS cheese journal two workers x two quantities x six stages x three loads, legacy consent, quarantine");
    }
}
