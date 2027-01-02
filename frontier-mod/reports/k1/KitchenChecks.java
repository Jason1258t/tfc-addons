package frontier;

import frontier.KitchenAccess.Binding;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.KitchenJob.Phase.*;

/** No TFC registry in this JVM. Stand-ins test inventory transfers; the server must prove cooking. */
public final class KitchenChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1), TOWN=id(2), WORKER=id(3), VACANCY=id(4), ORDER=id(5), OTHER=id(6);
    static UUID id(int n) { return new UUID(0,n); }
    static final BlockPos CORE=new BlockPos(1606,201,1611), POT=new BlockPos(1625,200,1612), STORE=POT.north(5);
    static final Binding B=new Binding(ORDER,TOWN,OWNER,WORKER,VACANCY,CORE,POT,STORE);
    static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
    static void denied(Runnable action) {
        try { action.run(); throw new AssertionError("expected refusal"); }
        catch (IllegalStateException | IllegalArgumentException expected) {}
    }
    static ChestBlockEntity chest() { return new ChestBlockEntity(STORE,Blocks.CHEST.defaultBlockState()); }
    static boolean accepts(ItemStack value, String id) {
        return value.is(switch(id) {
            case "tfc:food/carrot" -> Items.CARROT;
            case "tfc:food/cabbage" -> Items.BEETROOT;
            case "tfc:wood/log/oak" -> Items.OAK_LOG;
            case "tfc:ceramic/bowl" -> Items.BOWL;
            default -> throw new AssertionError(id);
        });
    }

    static void seed(Path path) throws Exception {
        var c=chest();
        var job=new KitchenJob(lookup);
        var data=c.getPersistentData();
        data.putString("Foreign","kept");
        job.begin(B,data);
        denied(()->job.begin(B,data));
        denied(()->new Binding(ORDER,TOWN,OWNER,WORKER,VACANCY,CORE,POT,POT.south(5)));
        denied(()->new Binding(ORDER,TOWN,OWNER,WORKER,VACANCY,CORE,POT,POT.above()));
        denied(()->job.replay(OWNER,CORE,ORDER,OTHER,STORE));
        denied(()->job.replay(OTHER,CORE,ORDER,WORKER,STORE));
        var carrots=new ItemStack(Items.CARROT,4);
        carrots.set(DataComponents.CUSTOM_NAME,Component.literal("Урожай K1"));
        c.setItem(0,new ItemStack(Items.BEETROOT,1));
        c.setItem(2,carrots);
        c.setItem(3,new ItemStack(Items.OAK_LOG,2));
        c.setItem(4,new ItemStack(Items.BOWL,1));
        c.setItem(6,new ItemStack(Items.EMERALD,3));
        var before=c.saveCustomOnly(lookup);
        check(!job.collect(c,data,KitchenChecks::accepts) && before.equals(c.saveCustomOnly(lookup)),"one bowl");
        check(!job.collect(c,new CompoundTag(),KitchenChecks::accepts) && before.equals(c.saveCustomOnly(lookup)),"no stamp");
        c.setItem(5,new ItemStack(Items.BOWL,1));
        var root=new CompoundTag();
        root.put("Job",job.save(new CompoundTag(),lookup));
        root.put("Chest",c.saveCustomOnly(lookup));
        NbtIo.writeCompressed(root,path);
        System.out.println("PASS JVM1 same-chunk gate, owner, cook, duplicate, one bowl atomic refusal, snapshot PICKUP");
    }

    static void reload(Path path) throws Exception {
        var root=NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        var c=chest();
        c.loadCustomOnly(root.getCompound("Chest"),lookup);
        var data=c.getPersistentData();
        var pending=root.getCompound("Job");
        var job=KitchenJob.load(pending,lookup);
        check(job.replay(OWNER,CORE,ORDER,WORKER,STORE).phase().equals("PICKUP"),"replay");
        check(job.collect(c,data,KitchenChecks::accepts),"collect");
        check(!job.collect(c,data,KitchenChecks::accepts),"repeat collect");
        check(!KitchenJob.load(pending,lookup).collect(c,data,KitchenChecks::accepts),"stale against newer chest");
        check(c.getItem(0).isEmpty() && c.countItem(Items.CARROT)==2 && c.countItem(Items.BOWL)==0
                && c.countItem(Items.OAK_LOG)==1 && c.countItem(Items.EMERALD)==3,"exact stock");
        var raw=job.save(new CompoundTag(),lookup);
        var row=raw.getList("Orders",Tag.TAG_COMPOUND).getCompound(0);
        var items=row.getList("Cargo",Tag.TAG_COMPOUND);
        var one=ItemStack.parse(lookup,items.getCompound(0)).orElseThrow();
        check(items.size()==6 && ItemStack.matches(c.getItem(2).copyWithCount(1),one),"basket and custom data");
        check(KitchenJob.load(raw,lookup).quarantined(),"wrong registry items refused");
        row.putString("Phase","HELD");
        var uncertain=KitchenJob.load(raw,lookup);
        check(!uncertain.quarantined() && uncertain.save(new CompoundTag(),lookup).equals(raw),"uncertain contents");
        check(!uncertain.collect(c,data,KitchenChecks::accepts),"held pickup");
        System.out.println("PASS JVM2 compressed job + real chest, six inputs once, stale marker, held items, custom components");
        // Prepare only the return leg from two separate stand-ins. No cooking or game item IDs asserted here.
        items.clear();
        for (int i=0;i<2;i++) {
            var soup=new ItemStack(Items.MUSHROOM_STEW);
            soup.set(DataComponents.CUSTOM_NAME,Component.literal("Миска "+i));
            items.add(soup.save(lookup));
        }
        var returned=KitchenJob.load(raw,lookup);
        returned.advance(data,RETURN);
        for (int i=1;i<27;i++) c.setItem(i,new ItemStack(Items.STONE,64));
        var full=c.saveCustomOnly(lookup);
        check(!returned.deliver(c,data) && full.equals(c.saveCustomOnly(lookup)),"one free slot atomic");
        c.removeItemNoUpdate(8);
        check(returned.deliver(c,data) && !returned.deliver(c,data),"delivery replay");
        check(c.countItem(Items.MUSHROOM_STEW)==2 && c.getItem(8).getHoverName().getString().equals("Миска 1")
                && data.getString("Foreign").equals("kept"),"both servings unchanged");
        var done=KitchenJob.load(returned.save(new CompoundTag(),lookup),lookup);
        check(done.replay(OWNER,CORE,ORDER,WORKER,STORE).served()==2,"DONE after restart");
        denied(()->done.begin(B,data));
        var b=new Binding(OTHER,TOWN,OWNER,WORKER,VACANCY,CORE,POT,STORE);
        done.begin(b,data);
        done.advance(data,CANCELLED);
        check(KitchenJob.load(done.save(new CompoundTag(),lookup),lookup).owned(OWNER,OTHER).phase().equals("CANCELLED"),"cancel");
        System.out.println("PASS full chest atomic refusal, two bowls, exact metadata, DONE and CANCELLED restart, retired UUID");
        for (String key:List.of("Phase","Cargo","Cook","Store","Owner","Order","Vacancy")) {
            var broken=pending.copy();
            broken.getList("Orders",Tag.TAG_COMPOUND).getCompound(0).remove(key);
            var held=KitchenJob.load(broken,lookup);
            check(held.quarantined() && held.save(new CompoundTag(),lookup).equals(broken),"damaged "+key);
        }
        var duplicate=pending.copy();
        var rows=duplicate.getList("Orders",Tag.TAG_COMPOUND);
        rows.add(rows.getCompound(0).copy());
        check(KitchenJob.load(duplicate,lookup).quarantined(),"duplicate");
        System.out.println("PASS quarantine and preserve invalid rows or duplicate IDs");
    }

    static void employment() {
        var roster=new SettlementRoster();
        var pay=new SettlementPayroll();
        var routines=new ResidentRoutineData();
        var town=roster.ensure(CORE.asLong(),OWNER);
        long bed=CORE.north(3).asLong();
        roster.addHome(town,bed);
        roster.treasury(town,CORE.east(3).asLong());
        boolean cook=SettlementRoles.get().contains("cook");
        var v=roster.addVacancy(town,cook?"cook":"artisan",bed,POT.asLong(),"tfc:pot",1024);
        roster.reserve(town,v.id(),WORKER,1024,0);
        var b=new Binding(ORDER,town.id(),OWNER,WORKER,v.id(),CORE,POT,STORE);
        roster.transition(town,WORKER,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);
        check(!KitchenAccess.authorized(b,roster,pay,routines),"not hired");
        roster.transition(town,WORKER,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
        check(!KitchenAccess.authorized(b,roster,pay,routines),"not paid");
        pay.open(town.core(),WORKER,0);
        check(KitchenAccess.authorized(b,roster,pay,routines)==cook,"profession");
        roster.missing(town,WORKER,1);
        check(!KitchenAccess.authorized(b,roster,pay,routines),"no bed");
        roster.missing(town,WORKER,-1);
        roster.treasury(town,STORE.asLong());
        check(!KitchenAccess.authorized(b,roster,pay,routines),"no treasury");
        System.out.println("PASS municipal payroll, bed, store, "+(cook?"cook accepted":"artisan denied, cook provided by integration"));
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("seed")) seed(Path.of(args[1]));
        else { reload(Path.of(args[1])); employment(); }
    }
}
