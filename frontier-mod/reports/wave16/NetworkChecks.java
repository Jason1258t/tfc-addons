package frontier;

import frontier.NetworkLedger.Grant;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.LandBook.Action.*;

public final class NetworkChecks {
    static final UUID owner=new UUID(16,1), town=new UUID(16,2), seal=new UUID(16,3), other=new UUID(16,4);
    static final BlockPos anchor=new BlockPos(25,70,7), next=anchor.west(), port=anchor.east();
    static final String fs="functionalstorage:storage_controller", tank="create:fluid_tank",
            iron="better_fluids:iron_tank", dim="minecraft:overworld";
    static int checks;
    static void test(boolean ok) {
        if (!ok) throw new AssertionError("Network #"+checks);
        checks++;
    }
    static void refuse(Runnable task) {
        try {task.run();} catch (IllegalArgumentException|IllegalStateException ex) {checks++;return;}
        throw new AssertionError("Unexpected permission "+checks);
    }
    static StorageNetworks.Network network(String id,BlockPos controller,Set<BlockPos> sections,int count) {
        return new StorageNetworks.Network(new StorageController.Root(controller,id,null,"test",count,sections),sections,count);
    }
    static Grant grant(String id) {return new Grant(town,owner,anchor,id,seal);}
    public static void main(String[] args) {
        var g=grant(fs);
        var l=new NetworkLedger();
        test(l.at(anchor)==null && l.revision()==0);
        l.change(g,0,true);
        test(l.at(anchor)==g && l.own(town,owner).size()==1);
        test(l.own(other,owner).isEmpty() && l.own(town,other).isEmpty());
        refuse(()->l.change(g,0,false));
        refuse(()->l.change(g,1,true));
        refuse(()->l.change(new Grant(town,owner,port,fs,seal),1,true));
        refuse(()->l.change(new Grant(town,other,anchor,fs,seal),1,false));
        for (String id:new String[]{"minecraft:chest","functionalstorage:controller_extension",
                "create:stock_link","better_fluids:fluid_tap","functionalstorage:ender_drawer","unknown:storage_controller"})
            refuse(()->grant(id));
        var nbt=l.save(new CompoundTag(),null);
        var restored=NetworkLedger.load(nbt.copy());
        test(!restored.quarantined() && restored.at(anchor).equals(g));
        for (int n:new int[]{0,10,15,2})
            test(network(fs,anchor,Set.of(),n).contains(restored.at(anchor)));
        test(!network(fs,port,Set.of(),10).contains(g));
        test(!network("functionalstorage:framed_storage_controller",anchor,Set.of(),10).contains(g));
        test(nbt.equals(restored.save(new CompoundTag(),null)));
        var mark=StorageNetworks.origin(dim,anchor,owner,seal);
        test(StorageNetworks.proves(g,dim,fs,mark));
        test(!StorageNetworks.proves(g,dim,tank,mark));
        test(!StorageNetworks.proves(g,"minecraft:the_nether",fs,mark));
        test(!StorageNetworks.proves(g,dim,fs,StorageNetworks.origin(dim,port,owner,seal)));
        test(!StorageNetworks.proves(g,dim,fs,StorageNetworks.origin(dim,anchor,owner,other)));
        test(!StorageNetworks.proves(g,dim,fs,StorageNetworks.origin(dim,anchor,other,seal)));
        test(!StorageNetworks.proves(g,dim,fs,new CompoundTag()));
        var moved=network(tank,next,Set.of(anchor,next,port),3);
        test(moved.contains(grant(tank)));
        test(!moved.contains(grant("create:item_vault")));
        test(!network(tank,next,Set.of(next),1).contains(grant(tank)));
        var plate="better_fluids:iron_tank_plate";
        test(network(plate,next,Set.of(next,anchor),2).contains(grant(iron)));
        test(!network(plate,next,Set.of(next),1).contains(grant(iron)));
        test(!network(plate,next,Set.of(next,anchor),2).contains(g));
        var o=new StorageNetworks.Offer(g,port,0,45,1200,true,new WeakReference<>(null));
        var q=new LandBook.Request(1,CONNECT_NETWORK,port,port,anchor,town,45,0);
        test(o.matches(q,town,owner,1199));
        test(!o.matches(q,town,owner,1200) && !o.matches(q,town,other,10) && !o.matches(q,other,owner,10));
        for (var bad:new LandBook.Request[]{
            new LandBook.Request(1,DISCONNECT_NETWORK,port,port,anchor,town,45,0),
            new LandBook.Request(1,CONNECT_NETWORK,port,port,next,town,45,0),
            new LandBook.Request(1,CONNECT_NETWORK,port,next,anchor,town,45,0),
            new LandBook.Request(1,CONNECT_NETWORK,port,port,anchor,town,46,0),
            new LandBook.Request(1,CONNECT_NETWORK,port,port,anchor,town,45,1)})
            test(!o.matches(bad,town,owner,1));
        restored.change(g,1,false);
        test(restored.own(town,owner).isEmpty() && restored.revision()==2);
        refuse(()->restored.change(g,1,true));
        for (int i=0;i<3;i++) {
            var broken=nbt.copy();
            var list=broken.getList("Networks",Tag.TAG_COMPOUND);
            if (i==0) list.add(g.write());
            if (i==1) list.getCompound(0).remove("Seal");
            if (i==2) broken.putLong("Revision",0);
            var locked=NetworkLedger.load(broken);
            test(locked.quarantined() && broken.equals(locked.save(new CompoundTag(),null)));
            refuse(()->locked.change(g,1,false));
        }
        System.out.println("F16 MODEL PASS checks="+checks+" fs=10>15 create=reroot iron=cut replaced=denied revoked=all");
    }
}
