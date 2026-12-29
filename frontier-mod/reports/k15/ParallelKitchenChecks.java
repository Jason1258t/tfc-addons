package frontier;

import frontier.KitchenAccess.Binding;
import frontier.KitchenJob.Phase;
import frontier.Supper.Reservation;
import frontier.Supper.Ticket;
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

/** The recipe is exercised on the stand. HELD keeps vanilla substitutes for the cargo isolation checks. */
public final class ParallelKitchenChecks {
    static HolderLookup.Provider lookup;
    static final UUID OWNER=id(1),WORKER=id(2);
    static final BlockPos CORE=new BlockPos(1606,201,1611), STORE=new BlockPos(1625,200,1607),POT=STORE.north(4);
    static final Binding A=make(10,WORKER,null), B=make(20,OWNER,null);
    static int checks;
    static UUID id(int n) { return new UUID(155,n); }
    static Binding make(int i,UUID buyer,UUID source) {
        boolean second=i==20 || i==21;
        var store=second?STORE.west(7):STORE;
        return new Binding(id(i),id(3),OWNER,id(second?24:14),id(second?25:15),CORE,store.north(4),store,true,
                new Reservation(new Ticket(buyer,id(100+i)),null,6,!buyer.equals(OWNER)),source);
    }
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("K15 check "+checks);
        checks++;
    }
    static void denied(Runnable callback) {
        try { callback.run(); throw new AssertionError("accepted "+checks); }
        catch (IllegalArgumentException|IllegalStateException expected) { checks++; }
    }
    static ChestBlockEntity chest(Binding b) { return new ChestBlockEntity(b.store(),Blocks.CHEST.defaultBlockState()); }

    // A cold batch image is comparison data, never cargo. No TFC items are registered in this JVM.
    static ListTag ingredients() {
        var result=new ListTag();
        for (int i=0;i<3;i++) {
            var item=new CompoundTag();
            item.putString("id",KitchenTfc.INPUTS.get(i));
            item.putInt("count",1);
            var food=new CompoundTag();
            food.putLong("creation_date",7056000+i);
            var components=new CompoundTag();
            components.put("tfc:food",food);
            item.put("components",components);
            result.add(item);
        }
        check(KitchenTfc.validIngredients(result));
        for (int i=0;i<3;i++) {
            var bad=result.copy();
            bad.getCompound(i).getCompound("components").getCompound("tfc:food").putLong("creation_date",-4);
            check(!KitchenTfc.validIngredients(bad));
            bad=result.copy();
            bad.getCompound(i).putInt("count",2);
            check(!KitchenTfc.validIngredients(bad));
            bad=result.copy();
            bad.getCompound(i).putString("id",KitchenTfc.BOWL);
            check(!KitchenTfc.validIngredients(bad));
        }
        return result;
    }

    static void seed(Path file) throws Exception {
        var c=chest(A);
        var d=chest(B);
        var a=c.getPersistentData();
        var b=d.getPersistentData();
        var seed=new KitchenJob(lookup);
        seed.begin(A,a);
        var legacy=seed.save(new CompoundTag(),lookup);
        var job=KitchenJob.load(legacy,lookup);
        check(!job.quarantined() && job.save(new CompoundTag(),lookup).equals(legacy));
        denied(()->job.checkLunchHistory(A.town(),WORKER,LunchLedger.EMPTY));
        job.checkLunchHistory(B.town(),id(6),LunchLedger.EMPTY);
        var first=a.copy();
        var other=new Binding(id(40),id(41),id(42),id(43),id(44),CORE.east(48),POT.east(48),STORE.east(48),true,
                new Reservation(new Ticket(id(42),id(140)),null,6));
        var unrelated=new CompoundTag();
        job.begin(other,unrelated);
        denied(()->job.owned(OWNER,other.order()));
        denied(()->job.replay(other.owner(),CORE,A.order(),A.cook(),STORE));
        denied(()->job.begin(make(20,WORKER,null),b));
        for (var clash:List.of(
                new Binding(id(50),A.town(),OWNER,A.cook(),B.vacancy(),CORE,B.pot(),B.store()),
                new Binding(id(51),A.town(),OWNER,B.cook(),A.vacancy(),CORE,B.pot(),B.store()),
                new Binding(id(52),A.town(),OWNER,B.cook(),B.vacancy(),CORE,A.pot(),B.store()),
                new Binding(id(53),A.town(),OWNER,B.cook(),B.vacancy(),CORE,B.pot(),A.store()),
                new Binding(id(54),A.town(),OWNER,B.cook(),B.vacancy(),CORE,A.store(),B.store()),
                new Binding(A.order(),A.town(),OWNER,B.cook(),B.vacancy(),CORE,B.pot(),B.store()),
                new Binding(id(55),A.town(),OWNER,B.cook(),B.vacancy(),CORE,B.pot(),B.store(),true,
                        new Reservation(new Ticket(OWNER,A.reservation().first().receipt()),null,6)))) {
            denied(()->job.begin(clash,b));
        }
        check(b.isEmpty() && first.equals(a));
        job.begin(B,b);
        check(job.remainingOrders()==8189 && job.matches(a,A,Phase.PICKUP) && job.matches(b,B,Phase.PICKUP));
        denied(()->job.advance(new CompoundTag(),Phase.CANCELLED));
        job.advance(unrelated,Phase.CANCELLED);
        check(first.equals(a) && job.matches(b,B,Phase.PICKUP) && job.remainingOrders()==8189);
        var raw=job.save(new CompoundTag(),lookup);
        var only=KitchenJob.load(raw.copy(),lookup);
        only.advance(b.copy(),Phase.CANCELLED);
        check(only.owned(OWNER,A.order()).phase().equals("PICKUP"));
        check(only.owned(OWNER,B.order()).phase().equals("CANCELLED"));
        only.begin(make(21,OWNER,null),new CompoundTag());
        for (String key:List.of("Order","Cook","Vacancy","Store","Pot")) {
            var bad=raw.copy();
            var rows=bad.getList("Orders",Tag.TAG_COMPOUND);
            rows.getCompound(2).put(key,rows.getCompound(1).get(key).copy());
            var invalid=KitchenJob.load(bad,lookup);
            check(invalid.quarantined() && invalid.save(new CompoundTag(),lookup).equals(bad));
        }
        var rows=raw.getList("Orders",Tag.TAG_COMPOUND);
        var duplicate=raw.copy();
        duplicate.getList("Orders",Tag.TAG_COMPOUND).getCompound(2).getCompound("Reservation")
                .putUUID("Receipt0",A.reservation().first().receipt());
        check(KitchenJob.load(duplicate,lookup).quarantined());
        for (int i=1;i<=2;i++) {
            var row=rows.getCompound(i);
            row.putString("Phase","HELD");
            var soup=new ItemStack(Items.MUSHROOM_STEW);
            soup.set(DataComponents.CUSTOM_NAME,Component.literal("kitchen-"+i));
            row.getList("Cargo",Tag.TAG_COMPOUND).add(soup.save(lookup));
            if (i==1) {
                var old=legacy.copy();
                old.getList("Orders",Tag.TAG_COMPOUND).set(0,row.copy());
                var restored=KitchenJob.load(old,lookup);
                check(!restored.quarantined() && restored.save(new CompoundTag(),lookup).equals(old));
                restored.begin(B,new CompoundTag());
                check(restored.owned(OWNER,A.order()).phase().equals("HELD"));
            }
        }
        rows.getCompound(2).put("Ingredients",ingredients());
        var changed=raw.copy();
        changed.getList("Orders",Tag.TAG_COMPOUND).getCompound(2).getList("Ingredients",Tag.TAG_COMPOUND).remove(0);
        check(KitchenJob.load(changed,lookup).quarantined());
        var invalidPhase=legacy.copy();
        invalidPhase.getList("Orders",Tag.TAG_COMPOUND).getCompound(0).put("Ingredients",ingredients());
        check(KitchenJob.load(invalidPhase,lookup).quarantined());
        var temp=KitchenJob.load(raw,lookup);
        check(!temp.quarantined());
        temp.advance(b,Phase.HELD);
        check(temp.matches(b,B,Phase.HELD));
        var wrong=b.copy();
        wrong.getCompound("FrontierKitchen").getList("Ingredients",Tag.TAG_COMPOUND).remove(2);
        check(!temp.matches(wrong,B,Phase.HELD));
        var image=new CompoundTag();
        image.put("Job",raw);
        image.put("A",c.saveCustomOnly(lookup));
        image.put("B",d.saveCustomOnly(lookup));
        NbtIo.writeCompressed(image,file);
        System.out.println("K15 seed checks="+checks+" duplicate=blocked parties=isolated");
    }

    static void reload(Path file) throws Exception {
        var image=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var job=KitchenJob.load(image.getCompound("Job"),lookup);
        var c=chest(A);
        var d=chest(B);
        c.loadCustomOnly(image.getCompound("A"),lookup);
        d.loadCustomOnly(image.getCompound("B"),lookup);
        var a=c.getPersistentData();
        var b=d.getPersistentData();
        check(!job.quarantined() && job.remainingOrders()==8189);
        var untouched=c.saveCustomOnly(lookup);
        check(job.matches(b,B,Phase.HELD) && job.save(new CompoundTag(),lookup).equals(image.get("Job")));
        job.advance(b,Phase.RETURN);
        check(!b.getCompound("FrontierKitchen").contains("Ingredients"));
        check(!job.deliver(c,b) && !job.deliver(c,a));
        check(job.deliver(d,b) && !job.deliver(d,b));
        check(c.saveCustomOnly(lookup).equals(untouched) && d.getItem(0).getHoverName().getString().equals("kitchen-2"));
        check(job.owned(OWNER,A.order()).phase().equals("HELD") && job.owned(OWNER,B.order()).phase().equals("DONE"));
        job.recordSale(B,0,1);
        var second=make(21,OWNER,B.order());
        job.begin(second,b);
        job.advance(a,Phase.RETURN);
        check(job.deliver(c,a) && c.getItem(0).getHoverName().getString().equals("kitchen-1"));
        job.recordSale(A,0,1);
        var first=make(11,OWNER,A.order());
        job.begin(first,a);
        var both=KitchenJob.load(job.save(new CompoundTag(),lookup),lookup);
        check(!both.quarantined() && both.matches(a,first,Phase.PICKUP) && both.matches(b,second,Phase.PICKUP));
        denied(()->both.recordSale(A,0,1));
        both.advance(a,Phase.CANCELLED);
        check(both.owned(OWNER,first.order()).phase().equals("CANCELLED") && both.owned(OWNER,second.order()).phase().equals("PICKUP"));
        both.advance(b,Phase.DONE);
        both.recordSale(second,0,1);
        var ended=KitchenJob.load(both.save(new CompoundTag(),lookup),lookup);
        check(!ended.quarantined() && ended.remainingOrders()==8187);
        denied(()->ended.begin(make(10,OWNER,null),a));
        var restored=new Binding(id(31),A.town(),OWNER,A.cook(),A.vacancy(),CORE,A.pot(),A.store(),true,
                new Reservation(new Ticket(OWNER,id(131)),null,6),A.order());
        ended.begin(restored,a);
        check(ended.matches(a,restored,Phase.PICKUP));
        System.out.println("K15 MODEL PASS checks="+checks+" threeRuns=true reload=true orders=isolated pots=isolated cargo=isolated");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("seed")) seed(Path.of(args[1]));
        else reload(Path.of(args[1]));
    }
}
