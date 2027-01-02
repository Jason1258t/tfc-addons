package frontier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static frontier.RestaurantChecks.*;

/** No TFC or game server. Check tray and .sale agreement against ordinary Minecraft inventories. */
public final class ReadinessChecks {
    private static void title() {
        var core=new BlockPos(1606,201,1611);
        var store=new BlockPos(1625,200,1607);
        var local=new KitchenAccess.Binding(MEAL,id(6),FIRST,id(7),id(8),core,store.north(4),store,true);
        var old=new KitchenAccess.Binding(MEAL,id(6),FIRST,id(7),id(8),core,store.north(4),store);
        var data=new CompoundTag();
        check(!KitchenAccess.titled(local,data),"untitled");
        data.put(PrivateEmployment.KEY,PrivateEmployment.marker(id(6),FIRST,store.asLong()));
        check(KitchenAccess.titled(local,data) && !KitchenAccess.titled(old,data),"explicit mode");
        for (String key:List.of("FrontierDairyOrder","FrontierFieldOrder","FrontierFarmWork",
                SettlementImmigration.OWNER,CourierOrder.KEY)) {
            var other=data.copy();
            other.put(key,new CompoundTag());
            check(!KitchenAccess.titled(local,other),"conflict "+key);
        }
        for (String key:List.of("Contract","Owner","Town","Pos")) {
            var other=data.copy();
            other.getCompound(PrivateEmployment.KEY).putUUID(key,SECOND);
            check(!KitchenAccess.titled(local,other),"false title "+key);
        }
        for (var b:List.of(local,old)) {
            var job=new KitchenJob(lookup);
            var markers=new CompoundTag();
            job.begin(b,markers);
            job.advance(markers,KitchenJob.Phase.DONE);
            var saved=job.save(new CompoundTag(),lookup);
            check(saved.getList("Orders",10).getCompound(0).contains("Local")==b.local(),"mode marker");
            var reloaded=KitchenJob.load(saved.copy(),lookup);
            check(!reloaded.quarantined() && reloaded.save(new CompoundTag(),lookup).equals(saved),"receipt");
        }
        System.out.println("PASS K4 explicit title, nine conflicts blocked, old and local kitchen receipts");
    }

    private static void pantry(Path path) throws Exception {
        var c=chest();
        prepare(c);
        var desk=counter(c,path);
        denied(()->desk.inspect(ItemStack::copy));
        desk.open();
        check(desk.inspect(ItemStack::copy).equals(new Restaurant.Menu(2,6,0,0)),"before sale");
        var old=c.saveCustomOnly(lookup);
        var player=diner();
        player.container().setItem(3,new ItemStack(Items.EMERALD,6));
        check("OK".equals(desk.transact(player,FIRST,A,false)),"purchase");
        var image=c.saveCustomOnly(lookup);
        var one=new Restaurant.Menu(1,6,1,0);
        for (int i=0;i<20;i++) check(desk.inspect(ItemStack::copy).equals(one),"service");
        check(c.saveCustomOnly(lookup).equals(image) && c.countItem(Items.EMERALD)==6
                && player.container().countItem(Items.MUSHROOM_STEW)==1,"report changed stock");
        var stale=chest();
        stale.loadCustomOnly(old,lookup);
        denied(()->counter(stale,path).inspect(ItemStack::copy));
        var loaded=chest();
        loaded.loadCustomOnly(image,lookup);
        var next=counter(loaded,path);
        check(next.inspect(ItemStack::copy).equals(one) && next.transact(player,FIRST,A,false).equals("REPLAY"),
                "reload");
        loaded.setItem(1,soup("different"));
        check(next.inspect(ItemStack::copy).equals(new Restaurant.Menu(0,6,1,0)),"tampered dish");
        var plate=loaded.getPersistentData().getCompound(RestaurantCounter.KEY).getList("Plates",10).getCompound(0);
        plate.putUUID("Buyer",SECOND);
        denied(()->next.inspect(ItemStack::copy));
        plate.putUUID("Buyer",FIRST);
        plate.putUUID("Receipt",B);
        denied(()->next.inspect(ItemStack::copy));
        plate.putUUID("Receipt",A);
        denied(()->counter(loaded,path.resolveSibling("missing")).inspect(ItemStack::copy));
        check(new KitchenReadiness.Report(true,1,true,MEAL,FIRST,c.getBlockPos(),"").ready()
                && !new KitchenReadiness.Report(true,1,false,MEAL,FIRST,c.getBlockPos(),"").ready()
                && !new KitchenReadiness.Report(true,0,true,MEAL,FIRST,c.getBlockPos(),"").ready()
                && !new KitchenReadiness.Report(false,2,true,MEAL,FIRST,c.getBlockPos(),"").ready(),"gates");
        System.out.println("PASS K4 sale 6, remaining 1, 20 read-only reports, replay, stale store, missing file and changed plate rejected");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        title();
        pantry(Files.createDirectories(Path.of(args[0])).resolve("k4"));
    }
}
