package frontier;

import frontier.NetworkLedger.Grant;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import static frontier.NetworkChecks.*;

public final class DesignationChecks {
    // Reproduce the F16 schema independently of the current Grant encoder.
    static CompoundTag legacy() {
        var row=new CompoundTag();
        row.putUUID("Town",town);
        row.putUUID("Owner",owner);
        row.putLong("Anchor",anchor.asLong());
        row.putString("Block",tank);
        row.putUUID("Seal",seal);
        var list=new ListTag();
        list.add(row);
        var n=new CompoundTag();
        n.putInt("Schema",1);
        n.putBoolean("Quarantined",false);
        n.putLong("Revision",1);
        n.put("Networks",list);
        return n;
    }

    static CompoundTag save(NetworkLedger ledger) {
        return ledger.save(new CompoundTag(),null);
    }

    static void corrupt(CompoundTag n) {
        var locked=NetworkLedger.load(n);
        test(locked.quarantined() && n.equals(save(locked)));
        refuse(()->locked.at(anchor));
        refuse(()->locked.designate(grant(tank),1,true));
    }

    static void identity() {
        var l=NetworkLedger.load(legacy());
        var shared=l.at(anchor);
        test(legacy().equals(save(l)) && shared.equals(grant(tank)) && shared.irrigation()==null);
        refuse(()->l.designate(shared,0,true));
        refuse(()->l.designate(shared,1,false));
        refuse(()->l.designate(new Grant(town,other,anchor,tank,seal),1,true));
        refuse(()->l.designate(new Grant(other,owner,anchor,tank,seal),1,true));
        refuse(()->l.designate(new Grant(town,owner,anchor,tank,other),1,true));
        test(legacy().equals(save(l)));
        l.designate(shared,1,true);
        var dedicated=l.at(anchor);
        test(l.revision()==2 && dedicated.irrigation()!=null && dedicated.seal().equals(shared.seal()));
        refuse(()->l.designate(dedicated,2,true));
        refuse(()->l.designate(shared,2,true));
        refuse(()->l.designate(dedicated,1,false));
        refuse(()->l.change(shared,2,false));
        var stored=save(l);
        var reopened=NetworkLedger.load(stored.copy());
        test(!reopened.quarantined() && stored.equals(save(reopened)) && dedicated.equals(reopened.at(anchor)));
        reopened.designate(dedicated,2,false);
        test(reopened.at(anchor).equals(shared) && reopened.revision()==3);
        reopened.designate(shared,3,true);
        var renewed=reopened.at(anchor);
        test(!renewed.irrigation().equals(dedicated.irrigation()));
        refuse(()->reopened.designate(dedicated,4,false));
        reopened.change(renewed,4,false);
        test(reopened.at(anchor)==null);
        refuse(()->reopened.change(renewed,5,true));
        reopened.change(shared,5,true);
        test(reopened.at(anchor).irrigation()==null);
        reopened.designate(shared,6,true);
        var last=reopened.at(anchor);
        test(!last.irrigation().equals(renewed.irrigation()) && !last.irrigation().equals(dedicated.irrigation()));
        for (String id:new String[]{fs,"create:item_vault"}) {
            var storage=new NetworkLedger();
            storage.change(grant(id),0,true);
            refuse(()->storage.designate(grant(id),1,true));
            refuse(()->new Grant(town,owner,anchor,id,seal,other));
            test(storage.at(anchor).equals(grant(id)) && storage.revision()==1);
        }
        for (int i=0;i<4;i++) {
            var n=stored.copy();
            var list=n.getList("Networks",Tag.TAG_COMPOUND);
            var row=list.getCompound(0);
            switch (i) {
                case 0 -> row.putUUID("Irrigation",LandBook.NONE);
                case 1 -> row.putString("Irrigation","true");
                case 2 -> row.putString("Block",fs);
                case 3 -> {
                    var duplicate=row.copy();
                    duplicate.putLong("Anchor",next.asLong());
                    duplicate.putUUID("Seal",other);
                    list.add(duplicate);
                }
            }
            corrupt(n);
        }
    }

    static void joins(String a,String b,boolean reverse,boolean foreign,boolean both) {
        var g=grant(a);
        var second=new Grant(foreign?other:town,foreign?other:owner,port,b,other);
        var l=new NetworkLedger();
        l.change(reverse?second:g,0,true);
        l.change(reverse?g:second,1,true);
        l.designate(g,2,true);
        if (both) l.designate(second,3,true);
        var restored=NetworkLedger.load(save(l));
        var mine=restored.at(anchor);
        var adjacent=restored.at(port);
        test(mine.irrigation()!=null && (adjacent.irrigation()!=null)==both);
        test(restored.own(town,owner).size()==(foreign?1:2));
        for (var entry:new net.minecraft.core.BlockPos[]{anchor,next,port}) {
            var combined=network(entry.equals(port)?b:a,entry,Set.of(anchor,next,port),3);
            test(combined.contains(mine) && combined.contains(adjacent) && combined.conflict(restored));
        }
        var expanded=network(a,next,Set.of(anchor,next),2);
        var detached=network(b,port,Set.of(port),1);
        test(!expanded.conflict(restored) && expanded.contains(mine) && !expanded.contains(adjacent));
        test(!detached.conflict(restored) && !detached.contains(mine) && detached.contains(adjacent));
        test(StorageNetworks.proves(mine,dim,a,StorageNetworks.origin(dim,anchor,owner,seal)));
        test(!StorageNetworks.proves(mine,dim,a,StorageNetworks.origin(dim,anchor,owner,other)));
        test(save(l).equals(save(restored)));
    }

    public static void main(String[] args) {
        identity();
        for (int i=0;i<8;i++) {
            joins(tank,tank,(i&1)!=0,(i&2)!=0,(i&4)!=0);
            joins(iron,"better_fluids:iron_tank_plate",(i&1)!=0,(i&2)!=0,(i&4)!=0);
        }
        System.out.println("F18 MODEL PASS checks="+checks+" legacy=shared mixed=16 restart=identical reissued=fresh locked=4");
    }
}
