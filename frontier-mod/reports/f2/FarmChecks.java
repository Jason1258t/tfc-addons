package frontier;

import java.nio.file.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import static frontier.FarmMarket.*;
import static frontier.FarmMarket.Action.*;

/** Plain JVM with real MC containers, ItemStack components and codecs. No server, FML mod discovery or registry edits. */
public final class FarmChecks {
    static HolderLookup.Provider lookup;
    static Path dir;
    static int sequence;
    static final UUID OWNER=id(), TOWN=id(), ALICE=id(), BOB=id();
    static final BlockPos WORK=new BlockPos(2,70,2), CASH=new BlockPos(4,70,2);
    static UUID id() { return new UUID(0,++sequence); }
    static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
    static void held(Runnable action) {
        try { action.run(); } catch(IllegalStateException expected) { return; }
        throw new AssertionError("expected HELD");
    }

    // Only the tests map vanilla items onto the existing denominations.
    static int denom(ItemStack item) {
        if (!item.getComponentsPatch().isEmpty()) return -1;
        if (item.is(Items.GOLD_INGOT)) return 2;
        if (item.is(Items.IRON_INGOT)) return 3;
        if (item.is(Items.COPPER_INGOT)) return 4;
        if (item.is(Items.IRON_NUGGET)) return 5;
        return -1;
    }
    static FarmStore.Port port(int slots) {
        return new FarmStore.Port(new SimpleContainer(slots),new CompoundTag(),()->{});
    }
    static long money(FarmStore.Port port) {
        return FarmInventory.copy(port.container(),port.container().getContainerSize(),FarmChecks::denom).balance(0);
    }
    static void put(FarmStore.Port port,int slot,Item item,int count) {
        port.container().setItem(slot,new ItemStack(item,count));
    }
    static int find(FarmStore.Port port,Item item) {
        for(int i=0;i<port.container().getContainerSize();i++) if(port.container().getItem(i).is(item))return i;
        throw new AssertionError("missing "+item);
    }
    static Request request(Action a, UUID ref, int n, long unit, int slot) {
        return new Request(id(),OWNER,a,ref,n,unit,slot);
    }
    static Request op(Action a) { return request(a,null,0,0,-1); }
    static Request buy(UUID lot,int n,long price) { return request(BUY,lot,n,price,-1); }
    static final class Farm {
        Path path=dir.resolve("farm-"+id()+".dat");
        FarmStore.Port work=port(27), cash=port(27), alice=port(36), bob=port(36);
        Farm() { work.data().putUUID("FrontierFarmOwner",OWNER); } // explicit C3 consent
        long period=4;
        int bps=1000;
        FarmAccess.Terms terms=new FarmAccess.Terms(0,0,64,1);
        UUID lot;
        FarmStore load() { return new FarmStore(path,"test:farm",OWNER,lookup,FarmChecks::denom); }
        View view() { return load().view(work); }
        Result execute(Request q,UUID who,String expect) {
            var player=who==null?null:who.equals(ALICE)?alice:bob;
            var env=new FarmStore.Environment(TOWN,WORK,work,cash==null?null:CASH,cash,who,player,period,bps,terms);
            Result result;
            try { result=load().execute(env,q); }
            catch(Refusal failure) { result=new Result(failure.getMessage(),null); }
            check(result.status().equals(expect),q.action()+" expected "+expect+" got "+result);
            return result;
        }
        void stock(int count) {
            var carrots=new ItemStack(Items.CARROT,count);
            carrots.set(DataComponents.CUSTOM_NAME,Component.literal("batch F2"));
            work.container().setItem(0,carrots);
            var q=op(STOCK);
            execute(q,null,"OK");
            execute(q,null,"REPLAY");
            lot=q.id();
            check(work.container().getItem(0).isEmpty() && view().free()==count && view().balance()==0,"stock");
            view().stock().shrink(1);
            check(view().free()==count,"copy");
        }
        Request close() { return new Request(view().closeId(),OWNER,CLOSE,null,0,0,-1); }
    }

    static void example() {
        var f=new Farm();
        f.stock(18);
        put(f.alice,0,Items.GOLD_INGOT,1);
        put(f.alice,1,Items.IRON_INGOT,1);
        put(f.alice,2,Items.COPPER_INGOT,2);
        put(f.bob,0,Items.IRON_INGOT,6);
        f.terms=new FarmAccess.Terms(8,4,10,16);
        check(f.view().available(f.terms)==6 && f.view().available(null)==0,"personal/contract");
        f.execute(buy(f.lot,7,16),ALICE,"REFUSED");
        f.execute(buy(f.lot,6,15),ALICE,"REFUSED");
        var reserve=request(RESERVE,f.lot,6,16,-1);
        f.execute(reserve,ALICE,"OK");
        f.execute(reserve,ALICE,"REPLAY");
        f.execute(buy(f.lot,1,16),BOB,"REFUSED");
        f.execute(buy(reserve.id(),6,16),BOB,"CONFLICT");
        check(f.view().reserved()==6 && f.view().available(f.terms)==0 && money(f.alice)==96
                && f.alice.container().countItem(Items.CARROT)==0 && f.view().revenue()==0,"reserve no delivery");
        var sale=buy(reserve.id(),6,16);
        var receipt=f.execute(sale,ALICE,"OK").receipt();
        check(f.execute(sale,ALICE,"REPLAY").receipt().equals(receipt),"one receipt");
        f.execute(sale,BOB,"CONFLICT");
        f.execute(new Request(sale.id(),OWNER,BUY,reserve.id(),5,16,-1),ALICE,"CONFLICT");
        f.execute(buy(reserve.id(),6,16),ALICE,"CONFLICT");
        var goods=f.alice.container().getItem(find(f.alice,Items.CARROT));
        check(goods.getCount()==6 && goods.getHoverName().getString().equals("batch F2")
                && f.view().stock().getCount()==12 && money(f.alice)==0 && f.view().balance()==96,"sale");
        f.terms=new FarmAccess.Terms(0,0,1,16);
        put(f.bob,1,Items.WHEAT_SEEDS,1);
        var seeds=request(SUPPLY,null,1,16,1);
        f.execute(seeds,BOB,"OK");
        f.execute(seeds,BOB,"REPLAY");
        check(f.bob.container().countItem(Items.WHEAT_SEEDS)==0 && money(f.bob)==112
                && f.view().expenses()==16 && f.view().balance()==80,"cost");
        f.bps=2500;
        f.execute(buy(f.lot,1,16),BOB,"CONFLICT");
        var close=f.close();
        f.period++;
        var tax=f.execute(close,null,"OK").receipt();
        check(tax.spur()==8 && f.view().balance()==72 && money(f.cash)==8 && f.view().rateBps()==2500
                && f.view().closeAttempt()==2 && f.view().revenue()==0,"96-16-8");
        check(f.execute(close,null,"REPLAY").receipt().equals(tax) && money(f.cash)==8,"tax replay");
        f.execute(sale,ALICE,"REPLAY");
        check(money(f.alice)+money(f.bob)+money(f.cash)+f.view().balance()==192,"money");
        System.out.println("PASS stock=18 personal=8 promised=4 reserved=6 buyer=-96 seeds=16 farmer=72 tax=8 total=192 replay=stable");
    }

    static void returnsAndRemainder() {
        var f=new Farm();
        f.stock(10);
        put(f.alice,0,Items.IRON_NUGGET,24);
        f.terms=new FarmAccess.Terms(0,0,6,1);
        var reservation=request(RESERVE,f.lot,3,1,-1);
        f.execute(reservation,ALICE,"OK");
        f.execute(request(CANCEL,reservation.id(),0,0,-1),BOB,"CONFLICT");
        f.execute(request(CANCEL,reservation.id(),0,0,-1),ALICE,"OK");
        check(f.view().reserved()==0,"cancel");
        var sale=buy(f.lot,6,1);
        f.execute(sale,ALICE,"OK");
        int slot=find(f.alice,Items.CARROT);
        var refund=request(REFUND,sale.id(),0,0,slot);
        var actual=f.alice.container().getItem(slot);
        f.alice.container().setItem(slot,new ItemStack(Items.CARROT,6));
        f.execute(refund,ALICE,"REFUSED");
        f.alice.container().setItem(slot,actual);
        f.execute(refund,BOB,"DENIED");
        f.execute(refund,ALICE,"OK");
        f.execute(refund,ALICE,"REPLAY");
        f.execute(request(REFUND,sale.id(),0,0,slot),ALICE,"CONFLICT");
        check(f.view().free()==10 && f.view().refunds()==6 && money(f.alice)==24,"refund");
        f.execute(buy(f.lot,6,1),ALICE,"OK");
        f.period++;
        f.execute(f.close(),null,"OK");
        check(f.view().carryBps()==6000 && money(f.cash)==0,"fraction");
        put(f.work,1,Items.IRON_INGOT,1);
        f.execute(op(FUND),null,"OK");
        check(f.view().revenue()==0,"warehouse");
        put(f.bob,0,Items.WHEAT_SEEDS,1);
        f.terms=new FarmAccess.Terms(0,0,1,16);
        f.execute(request(SUPPLY,null,1,16,0),BOB,"OK");
        f.period++;
        f.execute(f.close(),null,"OK");
        check(f.view().carryBps()==6000 && money(f.cash)==0 && f.view().balance()==6,"loss");
        f.terms=new FarmAccess.Terms(0,0,4,1);
        f.execute(buy(f.lot,4,1),ALICE,"OK");
        f.period++;
        f.execute(f.close(),null,"OK");
        check(f.view().carryBps()==0 && money(f.cash)==1 && f.view().balance()==9,"carry");
        System.out.println("PASS reserve/cancel, refund=6 with component match, carry=6000 -> loss -16 -> carry=6000 -> tax=1 carry=0");
    }

    static void recall() {
        var f=new Farm();
        f.stock(3);
        var original=f.view().stock();
        put(f.work,1,Items.WHEAT_SEEDS,1);
        for (int i=2;i<27;i++) put(f.work,i,Items.STONE,64);
        Request recall=request(RECALL,f.lot,0,0,-1);
        f.execute(recall,ALICE,"DENIED");
        f.execute(request(RECALL,id(),0,0,-1),null,"CONFLICT");
        var reserve=request(RESERVE,f.lot,1,1,-1);
        f.execute(reserve,BOB,"OK");
        f.execute(recall,null,"CONFLICT");
        f.execute(request(CANCEL,reserve.id(),0,0,-1),BOB,"OK");
        f.execute(recall,null,"NO_SPACE");
        check(ItemStack.matches(f.view().stock(),original),"lost unclaimed food");
        f.work.container().removeItemNoUpdate(8);
        f.execute(recall,null,"OK");
        f.execute(recall,null,"REPLAY");
        check(f.view().stock().isEmpty() && f.view().lot()==null && f.view().revenue()==0
                && ItemStack.matches(f.work.container().getItem(8),original)
                && f.work.container().countItem(Items.WHEAT_SEEDS)==1,"recall ownership");
        f.stock(2);
        f.execute(recall,null,"REPLAY");
        check(f.view().free()==2 && f.work.container().countItem(Items.CARROT)==3,"new lot");
        System.out.println("PASS recall old lot once, reserve/full chest pauses, seeds and components intact, new stock independent");
    }

    static void changeAndDebt() {
        var f=new Farm();
        f.stock(4);
        f.terms=new FarmAccess.Terms(0,0,1,10);
        put(f.alice,0,Items.IRON_INGOT,1);
        var sale=buy(f.lot,1,10);
        f.execute(sale,ALICE,"NO_CHANGE");
        check(money(f.alice)==16 && f.view().balance()==0 && f.view().free()==4,"no mint");
        put(f.work,1,Items.IRON_NUGGET,6);
        f.execute(op(FUND),null,"OK");
        f.execute(sale,ALICE,"OK");
        check(money(f.alice)==6 && f.view().balance()==16,"change");
        f.period++;
        var close=f.close();
        var due=f.execute(close,null,"DUE");
        check(due.receipt().taxDue()==1 && due.receipt().spur()==0 && f.view().taxDue()==1,"due");
        f.execute(close,null,"DUE");
        check(money(f.cash)==0 && f.view().balance()==16 && f.view().closeId().equals(close.id()),"debt persisted");
        put(f.work,2,Items.IRON_NUGGET,1);
        f.execute(op(FUND),null,"OK");
        f.execute(close,null,"OK");
        f.execute(close,null,"REPLAY");
        check(f.view().taxDue()==0 && money(f.cash)==1 && f.view().balance()==16 && money(f.alice)==6,"paid once");
        System.out.println("PASS exact change unavailable -> physical change=6, tax DUE=1 twice -> funded -> paid once");
    }

    static void checkOwnership() {
        var f=new Farm();
        put(f.work,0,Items.CARROT,2);
        var stock=op(STOCK);
        f.work.data().remove("FrontierFarmOwner");
        held(()->f.execute(stock,null,"OK"));
        check(!Files.exists(f.path) && f.work.data().isEmpty() && f.work.container().countItem(Items.CARROT)==2,
                "no implicit owner assignment");
        f.work.data().putUUID("FrontierFarmOwner",BOB);
        held(()->f.execute(stock,null,"OK"));
        check(!Files.exists(f.path) && f.work.data().getUUID("FrontierFarmOwner").equals(BOB)
                && f.work.container().countItem(Items.CARROT)==2,"foreign stock");
        f.work.data().putUUID("FrontierFarmOwner",OWNER);
        f.execute(stock,null,"OK");
        f.work.data().putUUID("FrontierFarmOwner",BOB);
        held(f::view);
        held(()->f.execute(stock,null,"REPLAY"));
        System.out.println("PASS C3 explicit owner required before STOCK, no implicit claim, foreign owner HELD before and after acceptance");
    }

    static void conflicts() throws Exception {
        var f=new Farm();
        f.stock(2);
        f.terms=null;
        f.execute(buy(f.lot,1,1),ALICE,"REFUSED");
        f.terms=new FarmAccess.Terms(0,0,2,1);
        put(f.alice,0,Items.IRON_NUGGET,5);
        for(int i=1;i<36;i++)put(f.alice,i,Items.STONE,64);
        f.execute(buy(f.lot,1,1),ALICE,"NO_SPACE");
        check(f.view().free()==2 && money(f.alice)==5,"no space");
        f.alice.container().setItem(1,ItemStack.EMPTY);
        f.execute(buy(id(),1,1),ALICE,"CONFLICT");
        f.execute(new Request(id(),id(),BUY,f.lot,1,1,-1),ALICE,"DENIED");
        f.execute(buy(f.lot,1,1),ALICE,"OK");
        var saved=f.path;
        var clone=Files.readAllBytes(saved);
        var work=f.work;
        f.work=port(27);
        held(f::view);
        f.work=work;
        var player=f.alice;
        f.alice=port(36);
        held(()->f.execute(buy(f.lot,1,1),ALICE,"OK"));
        f.alice=player;
        byte[] damaged=clone.clone();
        damaged[damaged.length-5]^=1;
        Files.write(saved,damaged);
        held(f::view);
        check(Arrays.equals(Files.readAllBytes(saved),damaged),"quarantine preserves damaged file");
        Files.write(saved,clone);
        f.alice=new FarmStore.Port(player.container(),player.data(),()->{throw new IllegalStateException("interrupted");});
        held(()->f.execute(buy(f.lot,1,1),ALICE,"OK"));
        held(f::view);
        check(money(f.alice)==3 && f.alice.container().countItem(Items.CARROT)==2,"one physical transfer");
        System.out.println("PASS consent, no space, wrong lot/owner, stale chest/player, corrupt journal, interrupted transfer -> HELD");
    }

    static void endpoint(CompoundTag root,String name,FarmStore.Port port,boolean reload) {
        var inv=port.container();
        if (reload) {
            var row=root.getCompound(name);
            for (String key : Set.copyOf(port.data().getAllKeys())) port.data().remove(key);
            port.data().merge(row.getCompound("Data"));
            for (int i=0;i<inv.getContainerSize();i++)
                inv.setItem(i,FarmInventory.parse(row,"Item"+i,lookup));
        } else {
            var row=new CompoundTag();
            row.put("Data",port.data().copy());
            for (int i=0;i<inv.getContainerSize();i++)
                row.put("Item"+i,inv.getItem(i).saveOptional(lookup));
            root.put(name,row);
        }
    }

    static void restart(boolean reload) throws Exception {
        var f=new Farm();
        f.terms=new FarmAccess.Terms(0,0,1,10);
        var stock=op(STOCK);
        var sale=buy(stock.id(),1,10);
        var path=dir.resolve("external.nbt");
        var root=reload ? NbtIo.readCompressed(path,NbtAccounter.create(1<<20)) : new CompoundTag();
        if (!reload) {
            var goods=new ItemStack(Items.CARROT,2);
            goods.set(DataComponents.CUSTOM_NAME,Component.literal("F2 restart"));
            f.work.container().setItem(0,goods);
            put(f.alice,0,Items.IRON_NUGGET,10);
            f.execute(stock,null,"OK");
            f.execute(sale,ALICE,"OK");
            var close=f.close();
            root.putUUID("Close",close.id());
            f.period++;
            f.execute(close,null,"OK");
        }
        endpoint(root,"Player",f.alice,reload);
        endpoint(root,"Work",f.work,reload);
        endpoint(root,"Cash",f.cash,reload);
        if (!reload) {
            NbtIo.writeCompressed(root,path);
            System.out.println("PASS first JVM saved STOCK, BUY, CLOSE, endpoint NBT");
            return;
        }
        f.period++;
        byte[] before=Files.readAllBytes(f.path);
        f.execute(stock,null,"REPLAY");
        check(f.execute(sale,ALICE,"REPLAY").receipt().spur()==10,"sale receipt");
        var close=new Request(root.getUUID("Close"),OWNER,CLOSE,null,0,0,-1);
        check(f.execute(close,null,"REPLAY").receipt().spur()==1,"tax receipt");
        check(Arrays.equals(before,Files.readAllBytes(f.path)) && f.view().free()==1 && f.view().balance()==9
                && f.view().closeAttempt()==2 && money(f.cash)==1 && money(f.alice)==0
                && f.alice.container().countItem(Items.CARROT)==1 && f.work.container().getItem(0).isEmpty()
                && f.alice.container().getItem(find(f.alice,Items.CARROT)).getHoverName().getString().equals("F2 restart"),
                "exactly once after restart");
        f.cash=port(27);
        held(()->f.execute(close,null,"REPLAY"));
        System.out.println("PASS second JVM replayed STOCK, BUY, CLOSE, unchanged journal, buyer goods=1 farmer=9 tax=1, replaced treasury HELD");
    }

    static void missingTreasury() {
        var f=new Farm();
        f.cash=null;
        f.stock(2);
        f.period++;
        f.execute(f.close(),null,"OK");
        f.terms=new FarmAccess.Terms(0,0,1,10);
        put(f.alice,0,Items.IRON_NUGGET,10);
        f.execute(buy(f.lot,1,10),ALICE,"OK");
        f.period++;
        var close=f.close();
        f.execute(close,null,"DUE");
        f.execute(buy(f.lot,1,10),ALICE,"CONFLICT");
        f.cash=port(27);
        for(int i=0;i<27;i++)put(f.cash,i,Items.STONE,64);
        f.execute(close,null,"DUE");
        check(f.view().balance()==10 && f.view().taxDue()==1 && money(f.cash)==0,"full treasury");
        f.cash.container().setItem(5,ItemStack.EMPTY);
        f.execute(close,null,"OK");
        check(f.view().balance()==9 && money(f.cash)==1,"municipal transfer");
        System.out.println("PASS missing treasury zero tax OK, positive tax DUE, full treasury DUE, cleared slot paid once");
    }

    static void twoShelves() {
        var f=new Farm();
        f.stock(6);
        f.terms=new FarmAccess.Terms(0,0,6,3);
        put(f.alice,0,Items.IRON_NUGGET,24);
        put(f.bob,0,Items.IRON_NUGGET,24);
        var hold=request(RESERVE,f.lot,2,3,-1);
        f.execute(hold,ALICE,"OK");
        put(f.work,0,Items.POTATO,5);
        var second=op(STOCK);
        f.execute(second,null,"OK");
        f.execute(second,null,"REPLAY");
        put(f.work,0,Items.CARROT,1);
        f.execute(op(STOCK),null,"CONFLICT");
        check(f.work.container().countItem(Items.CARROT)==1,"no second sale of same crop");
        var right=request(RESERVE,second.id(),3,3,-1);
        f.execute(right,BOB,"OK");
        var rows=f.load().views(f.work);
        check(rows.size()==2 && rows.getFirst().free()==4 && rows.getLast().free()==2,"independent stock");
        f.execute(buy(second.id(),3,3),ALICE,"REFUSED");
        f.execute(buy(right.id(),3,3),ALICE,"CONFLICT");
        var bought=buy(right.id(),3,3);
        f.execute(bought,BOB,"OK");
        f.execute(buy(hold.id(),2,3),ALICE,"OK");
        var refund=request(REFUND,bought.id(),0,0,find(f.bob,Items.POTATO));
        f.execute(refund,BOB,"OK");
        f.execute(refund,BOB,"REPLAY");
        rows=f.load().views(f.work);
        check(rows.getFirst().free()==4 && rows.getLast().free()==5
                && rows.stream().allMatch(v->v.revenue()==15 && v.refunds()==9 && v.balance()==6
                    && v.reserved()==0 && v.closeId().equals(f.view().closeId())),"refund restores exact shelf");
        f.execute(buy(second.id(),2,3),BOB,"OK");
        f.period++;
        var close=f.close();
        f.execute(close,null,"OK");
        f.execute(close,null,"REPLAY");
        check(money(f.cash)==1 && f.load().views(f.work).stream().allMatch(v->v.balance()==11 && v.carryBps()==2000),
                "two crops, one tax on 12 and one carry");
        check(money(f.alice)+money(f.bob)+money(f.cash)+f.view().balance()==48,"no double counting");
        System.out.println("PASS F2 two lots, exact refund, tax 1 on net 12, 0.2 carry, same 48 coins");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args.length==2) {
            dir=Files.createDirectories(Path.of(args[1]));
            restart(args[0].equals("reload"));
            return;
        }
        dir=Files.createTempDirectory(Path.of("build/f2"),"checks-");
        example();
        returnsAndRemainder();
        twoShelves();
        changeAndDebt();
        checkOwnership();
        conflicts();
        missingTreasury();
        recall();
    }
}
