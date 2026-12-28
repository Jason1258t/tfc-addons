package frontier;

import frontier.CourierAccess.Binding;
import frontier.CourierOrder.Port;
import frontier.SettlementResidency.Contract;
import frontier.SettlementResidency.Person;
import frontier.SettlementResidency.Stage;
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
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.CourierJob.Phase.*;
import static frontier.SettlementResidency.Form.*;

/** Real vanilla chest logic and codecs. Arrival signals stand in for live NPC/world observations. */
public final class CourierChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1), TOWN=id(2), WORKER=id(3), VACANCY=id(4), ORDER=id(5), OTHER=id(6);
    static UUID id(int n) { return new UUID(0,n); }
    static final BlockPos CORE=new BlockPos(1606,201,1611), WORK=CORE.offset(8,-1,0), DEST=CORE.offset(19,-1,0);
    static final Binding B=new Binding(TOWN,OWNER,CORE,OWNER,WORKER,MUNICIPAL,VACANCY,WORK,DEST);
    static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
    static void denied(Runnable action) {
        try { action.run(); throw new AssertionError("expected refusal"); }
        catch (IllegalStateException | IllegalArgumentException expected) {}
    }
    static ItemStack goods(int count) {
        var stack=new ItemStack(Items.CARROT,count);
        stack.set(DataComponents.CUSTOM_NAME,Component.literal("Партия 17"));
        stack.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(17));
        return stack;
    }
    static Port chest(BlockPos pos) {
        return new Port(new ChestBlockEntity(pos, Blocks.CHEST.defaultBlockState()));
    }
    static CompoundTag save(Port port) {
        return ((ChestBlockEntity)port.items()).saveCustomOnly(lookup);
    }
    static Port read(BlockPos pos, CompoundTag n) {
        var be=new ChestBlockEntity(pos,Blocks.CHEST.defaultBlockState());
        be.loadCustomOnly(n,lookup);
        return new Port(be);
    }

    static class Scene {
        CourierJob book=new CourierJob(lookup);
        Port source=chest(WORK), dest=chest(DEST);
        Scene() {
            source.items().setItem(0,goods(6));
            source.items().setItem(1,new ItemStack(Items.DIAMOND,5));
            source.data().putUUID("OtherContract",WORKER);
        }
        CourierOrder o() { return book.owned(OWNER,ORDER); }
        CourierJob.View view() { return book.replay(OWNER,CORE,ORDER,WORKER,DEST,4); }
        void reserve() { book.reserve(ORDER,B,4,source,dest); }
        void visit(BlockPos pos) { book.visit(o(),source,dest,pos); }
        CompoundTag image() { return book.save(new CompoundTag(),lookup); }
        void reload() {
            book=CourierJob.load(image(),lookup);
            check(!book.quarantined(),"valid reload");
        }
        void counts(int work,int cargo,int delivered) {
            check(source.items().getItem(0).getCount()==work && view().cargo().getCount()==cargo
                    && dest.items().countItem(Items.CARROT)==delivered,"inventory counts: "+work+"/"+cargo+"/"+delivered);
            check(source.items().getItem(1).getCount()==5 && source.data().getUUID("OtherContract").equals(WORKER),
                    "unrelated slot and tag unchanged");
        }
    }

    static void seed(Path file) throws Exception {
        var f=new Scene();
        f.reserve();
        f.counts(6,0,0);
        f.reload();
        f.visit(WORK);
        f.counts(2,4,0);
        check(f.view().phase()==CARRYING,"pickup");
        var root=new CompoundTag();
        root.put("Orders",f.image());
        root.put("Source",save(f.source));
        root.put("Receiver",save(f.dest));
        NbtIo.writeCompressed(root,file);
        System.out.println("PASS JVM 1: actual chest slot 0, persisted reservation, pickup, compressed order and chest NBT (2/4/0)");
    }
    static void reload(Path file) throws Exception {
        var root=NbtIo.readCompressed(file,NbtAccounter.create(1<<20));
        var f=new Scene();
        f.book=CourierJob.load(root.getCompound("Orders"),lookup);
        f.source=read(WORK,root.getCompound("Source"));
        f.dest=read(DEST,root.getCompound("Receiver"));
        f.counts(2,4,0);
        check(f.view().phase()==CARRYING,"resume");
        f.view().cargo().shrink(4);
        for(int i=0;i<100;i++) f.visit(null);
        f.visit(WORK);
        f.counts(2,4,0);
        f.visit(DEST);
        f.counts(2,0,4);
        check(ItemStack.matches(goods(4),f.dest.items().getItem(0)),"components persisted");
        var receipt=f.image();
        f.reload();
        for (int i=0;i<20;i++) {
            f.visit(DEST);
            check(f.view().phase()==DONE,"replay");
        }
        denied(()->f.book.cancelOwned(OWNER,ORDER));
        f.counts(2,0,4);
        check(receipt.equals(f.image()),"unchanged receipt");
        System.out.println("PASS JVM 2: restored both chests and cargo, 100 missing arrivals and wrong endpoint, exact components, 20 DONE replays (2/0/4)");
    }

    static void shortage() {
        var f=new Scene();
        denied(()->f.book.reserve(ORDER,B,7,f.source,f.dest));
        denied(()->f.book.reserve(ORDER,B,0,f.source,f.dest));
        denied(()->f.book.reserve(ORDER,B,2,f.source,f.source));
        check(!f.source.data().contains(CourierOrder.KEY),"no partial reservation");
        f.reserve();
        f.source.items().removeItem(0,3);
        check(!f.o().ready(f.source,f.dest,lookup),"shortage pauses dispatch");
        f.visit(WORK);
        f.counts(3,0,0);
        var other=goods(6);
        other.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(18));
        f.source.items().setItem(0,other);
        f.visit(WORK);
        f.counts(6,0,0);
        check(f.view().phase()==RESERVED,"changed component");
        f.source.items().setItem(0,goods(6));
        var source=f.source;
        f.source=chest(WORK);
        f.source.items().setItem(0,goods(6));
        f.visit(WORK);
        check(f.view().phase()==RESERVED && f.source.items().getItem(0).getCount()==6,"replacement source");
        f.source=read(WORK,save(source));
        f.visit(WORK);
        f.counts(6,0,0);
        f.source=source;
        var stale=read(WORK,save(source));
        f.visit(WORK);
        var receiver=f.dest;
        f.dest=chest(DEST);
        f.visit(DEST);
        f.counts(2,4,0);
        f.dest=read(DEST,save(receiver));
        f.visit(DEST);
        f.counts(2,4,0);
        f.dest=receiver;
        f.source=stale;
        f.visit(DEST);
        f.counts(6,4,0);
        f.source=source;
        for(int i=0;i<27;i++) f.dest.items().setItem(i,new ItemStack(Items.STONE,64));
        f.dest.items().setItem(0,goods(61));
        check(!f.o().ready(f.source,f.dest,lookup),"full receiver pauses dispatch");
        f.visit(DEST);
        f.counts(2,4,61);
        f.dest.items().setItem(0,goods(60));
        f.visit(DEST);
        f.counts(2,0,64);
        check(f.view().phase()==DONE,"retry after freeing space");
        System.out.println("PASS shortage, edited components, replacement source/receiver, stale pickup stamp, full receiver, exact merge 60+4");
    }

    static void cancel() {
        var f=new Scene();
        f.reserve();
        denied(()->f.book.replay(OTHER,CORE,ORDER,WORKER,DEST,4));
        denied(()->f.book.replay(OWNER,CORE,ORDER,WORKER,DEST,3));
        denied(()->f.book.replay(OWNER,CORE,ORDER,WORKER,DEST.east(),4));
        denied(()->f.book.cancelOwned(OTHER,ORDER));
        denied(()->f.book.reserve(id(7),B,2,f.source,f.dest));
        denied(()->f.book.reserve(id(8),B,2,chest(WORK),chest(DEST)));
        check(f.book.cancelOwned(OWNER,ORDER).phase()==CANCELLED,"early cancel");
        f.reload();
        f.visit(WORK);
        f.counts(6,0,0);
        var foreign=new Binding(TOWN,OWNER,CORE,OTHER,id(8),PRIVATE,id(8),WORK,DEST);
        denied(()->f.book.reserve(id(7),foreign,2,f.source,f.dest));
        f.book.reserve(id(7),B,2,f.source,f.dest);
        check(f.view().phase()==CANCELLED,"old UUID remains closed");
        var g=new Scene();
        g.reserve();
        g.visit(WORK);
        check(g.book.cancelOwned(OWNER,ORDER).phase()==RETURNING,"cancel while loaded");
        g.reload();
        g.visit(DEST);
        g.counts(2,4,0);
        g.source.items().setItem(0,new ItemStack(Items.APPLE,2));
        g.visit(WORK);
        g.counts(2,4,0);
        g.source.items().setItem(0,goods(2));
        g.visit(WORK);
        g.visit(WORK);
        g.counts(6,0,0);
        check(g.view().phase()==CANCELLED,"returned once");
        System.out.println("PASS owner, conflicting UUID, second booking, foreign stamp, cancel before/after pickup, blocked return, physical return to slot 0");
    }

    static void uncertain() {
        var f=new Scene();
        var faulty=new ChestBlockEntity(DEST,Blocks.CHEST.defaultBlockState()) {
            @Override public void setItem(int slot, ItemStack stack) {
                super.setItem(slot,stack);
                throw new IllegalStateException("interrupted after write");
            }
        };
        f.dest=new Port(faulty);
        f.reserve();
        f.visit(WORK);
        denied(()->f.visit(DEST));
        f.reload();
        check(f.view().phase()==HELD,"uncertain delivery");
        f.visit(DEST);
        f.counts(2,0,4);
        denied(()->f.book.cancelOwned(OWNER,ORDER));
        System.out.println("PASS interrupted write HELD");
    }

    static void integrity() {
        var f=new Scene();
        f.reserve();
        f.visit(WORK);
        for (String key : List.of("Cargo","Source","Order","Owner","Phase","Count")) {
            var n=f.image();
            n.getList("Orders",Tag.TAG_COMPOUND).getCompound(0).remove(key);
            var held=CourierJob.load(n,lookup);
            check(held.quarantined() && held.save(new CompoundTag(),lookup).equals(n),"quarantine "+key);
            denied(()->held.cancelOwned(OWNER,ORDER));
        }
        var n=f.image();
        var list=n.getList("Orders",Tag.TAG_COMPOUND);
        list.add(list.getCompound(0).copy());
        check(CourierJob.load(n,lookup).quarantined(),"duplicate ID");
        var old=f.image();
        f.visit(DEST);
        var rolled=CourierJob.load(old,lookup);
        rolled.visit(rolled.owned(OWNER,ORDER),f.source,f.dest,DEST);
        check(rolled.owned(OWNER,ORDER).phase()==CARRYING && f.dest.items().countItem(Items.CARROT)==4,
                "delivery marker blocks stale cargo");
        System.out.println("PASS six malformed images, duplicate UUID, stale cargo against delivery receipt");
    }

    static void employment() {
        var roster=new SettlementRoster();
        var payroll=new SettlementPayroll();
        var routines=new ResidentRoutineData();
        var t=roster.ensure(CORE.asLong(),OWNER);
        long core=t.core(), bed=WORK.north(3).asLong(), cash=CORE.east(3).asLong();
        roster.addHome(t,bed);
        roster.treasury(t,cash);
        var v=roster.addVacancy(t,"warehouse_keeper",bed,WORK.asLong(),"minecraft:chest",1024);
        roster.reserve(t,v.id(),WORKER,1024,0);
        roster.transition(t,WORKER,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);
        check(CourierAccess.employment(t,payroll,OWNER,WORKER,DEST)==null,"not hired");
        roster.transition(t,WORKER,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
        check(CourierAccess.employment(t,payroll,OWNER,WORKER,DEST)==null,"no account");
        payroll.open(core,WORKER,0);
        var b=CourierAccess.employment(t,payroll,OWNER,WORKER,DEST);
        check(b!=null && b.job().equals(v.id()) && b.source().equals(WORK)
                && CourierAccess.dedicated(roster,routines,b),"municipal keeper");
        check(CourierAccess.employment(t,payroll,OTHER,WORKER,DEST)==null,"foreign operator");
        roster.missing(t,WORKER,1);
        check(CourierAccess.employment(t,payroll,OWNER,WORKER,DEST)==null,"missing home");
        roster.missing(t,WORKER,-1);
        var farm=WORK.south(4);
        roster.addHome(t,bed=WORK.north(4).asLong());
        roster.approveFarm(t,id(20),bed,farm.asLong(),"minecraft:chest",1);
        check(CourierAccess.employment(t,payroll,OWNER,id(20),DEST)==null,"independent");
        roster.addHome(t,bed=WORK.north(5).asLong());
        var priv=WORK.south(5);
        var wallet=WORK.south(6);
        roster.registerPrivate(t,new Person(id(21),bed,priv.asLong(),"minecraft:chest",1,"warehouse_keeper",
                PRIVATE,Stage.SETTLED,new Contract(id(21),OTHER,wallet.asLong())));
        check(CourierAccess.employment(t,payroll,OWNER,id(21),DEST)==null,"town founder is not private employer");
        var pb=CourierAccess.employment(t,payroll,OTHER,id(21),DEST);
        check(pb!=null && pb.form()==PRIVATE && pb.source().equals(priv) && pb.owner().equals(OTHER)
                && pb.founder().equals(OWNER) && CourierAccess.dedicated(roster,routines,pb),"private binding only");
        var food=WORK.south(7);
        routines.point(core,OWNER,ResidentRoutineData.PointKind.FOOD,new ResidentRoutineData.Point(food.asLong(),"minecraft:chest"));
        for(var pos : List.of(farm,priv,wallet,food)) {
            var blocked=CourierAccess.employment(t,payroll,OWNER,WORKER,pos);
            check(!CourierAccess.dedicated(roster,routines,blocked),"protected "+pos);
        }
        roster.treasury(t,DEST.asLong());
        check(!CourierAccess.dedicated(roster,routines,b),"municipal treasury");
        payroll.hold(core);
        check(CourierAccess.employment(t,payroll,OWNER,WORKER,DEST)==null,"payroll held");
        System.out.println("PASS real C2 roster and payroll gates, C3 private employer binding, municipal/private treasuries, reserved farm and routine food protected");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("seed")) { seed(Path.of(args[1])); return; }
        reload(Path.of(args[1]));
        shortage();
        cancel();
        integrity();
        uncertain();
        employment();
    }
}
