package frontier;

import frontier.KitchenTrade.Quote;
import frontier.KitchenTrade.Wallet;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import static frontier.FarmMarket.*;
import static frontier.FarmMarket.Action.*;
import static frontier.TradeChecks.*;

/** Upgrade a real single-lot F2 fixture with a funded kitchen reservation. Never write into the fixture. */
final class MixedTradeChecks {
    private static final UUID second=id(100);
    private static final Quote heads=new Quote(seller,work,second,"tfc:food/cabbage",3908,2,3);
    private static final FarmAccess.Site site=new FarmAccess.Site(town,null,work,null,1,0,FreeFarmCounter.TERMS);

    private static List<Quote> offers(Counter f,boolean reserved) {
        return KitchenTrade.active(seller,site,f.book().views(f.bin),reserved,lookup);
    }

    private static void counts(Counter f,int carrots,int cabbages,boolean reserved) {
        var list=offers(f,reserved);
        test(list.size()==(carrots>0?1:0)+(cabbages>0?1:0));
        for (var q:list) {
            var match=q.lot().equals(lot)?quote:heads;
            test(q.item().equals(match.item()) && q.lot().equals(match.lot()) && q.date()==match.date()
                    && q.count()==(q.lot().equals(lot)?carrots:cabbages));
        }
    }

    private static CompoundTag read(Path path) throws Exception {
        return NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
    }

    static void seed(Path dir,Path fixture) throws Exception {
        Files.createDirectories(dir);
        var saved=read(fixture.resolve("order.nbt"));
        Files.copy(fixture.resolve("f2.dat"),dir.resolve("f2.dat"));
        var f=new Counter(dir);
        f.bin.data().merge(saved.getCompound("Bin"));
        var original=history(dir).getList("History",10);
        var w=KitchenTrade.read(saved.getCompound("Wallet"),lookup);
        test(w.funded() && w.quote().equals(quote) && w.save(lookup).equals(saved.get("Wallet")));
        counts(f,4,0,false);
        counts(f,2,0,true);
        f.check(w,RESERVE);
        test(KitchenTrade.single(offers(f,false),2).equals(quote));
        test(Arrays.equals(Files.readAllBytes(fixture.resolve("f2.dat")),Files.readAllBytes(dir.resolve("f2.dat"))));
        var product=new ItemStack(cabbage,5);
        var date=new CompoundTag();
        date.putLong("creation_date",heads.date());
        product.set(food,date);
        f.source.setItem(0,product);
        f.execute(new Request(second,seller,STOCK,null,0,0,-1),null,1,"OK");
        counts(f,4,5,false);
        var list=offers(f,false);
        test(KitchenTrade.choose(list,second,2).equals(heads));
        test(KitchenTrade.choose(list.reversed(),lot,2).equals(quote));
        deny(()->KitchenTrade.choose(list,lot,5));
        deny(()->KitchenTrade.choose(list,id(404),2));
        deny(()->KitchenTrade.single(list,2));
        deny(()->KitchenTrade.single(List.of(),2));
        var views=f.book().views(f.bin);
        deny(()->KitchenTrade.active(seller,site,List.of(views.getFirst(),views.getFirst()),false,lookup));
        var rank=KitchenStockTarget.rank(till,new KitchenStockTarget.Stock(6,0,1),3,6,list);
        test(rank.equals(List.of(heads)));
        var only=KitchenStockTarget.rank(till,new KitchenStockTarget.Stock(0,2,1),2,12,list);
        test(only.size()==1 && only.getFirst().lot().equals(lot) && only.getFirst().count()==4);
        var swapped=KitchenTrade.create(w.order(),kitchen,heads);
        deny(()->f.check(swapped,RESERVE));
        f.execute(swapped.request(RESERVE),swapped,1,"CONFLICT");
        var other=KitchenTrade.create(id(101),kitchen,heads);
        f.execute(other.request(RESERVE),other,1,"OK");
        f.execute(other.request(CANCEL),w,1,"CONFLICT");
        counts(f,4,3,false);
        counts(f,2,2,true);
        f.check(w,RESERVE);
        f.check(other,RESERVE);
        var rest=KitchenTrade.create(id(103),kitchen,KitchenTrade.choose(list,lot,4));
        f.execute(rest.request(RESERVE),rest,1,"OK");
        counts(f,0,3,false);
        counts(f,6,2,true);
        test(KitchenTrade.single(offers(f,false),2).equals(heads));
        deny(()->KitchenTrade.choose(offers(f,false),lot,1));
        f.execute(rest.request(CANCEL),rest,1,"OK");
        counts(f,4,3,false);
        counts(f,2,2,true);
        var updated=history(dir).getList("History",10);
        test(updated.size()==original.size()+4);
        for (int i=0;i<original.size();i++) test(original.get(i).equals(updated.get(i)));
        saved.put("Bin",f.bin.data().copy());
        saved.put("Cabbage",phase(other,"RESERVED").save(lookup));
        NbtIo.writeCompressed(saved,dir.resolve("mixed.nbt"));
        System.out.println("PASS JVM1 single-lot fixture unchanged, second crop, exact quotes, old purse retained checks="+checks);
    }

    static void resume(Path dir) throws Exception {
        var saved=read(dir.resolve("mixed.nbt"));
        var f=new Counter(dir);
        f.bin.data().merge(saved.getCompound("Bin"));
        Wallet w=KitchenTrade.read(saved.getCompound("Wallet"),lookup);
        var other=KitchenTrade.read(saved.getCompound("Cabbage"),lookup);
        f.check(w,RESERVE);
        f.check(other,RESERVE);
        counts(f,2,2,true);
        f.execute(w.request(BUY),w,1,"OK");
        var paid=phase(w,"BOUGHT");
        f.check(paid,BUY);
        f.execute(paid.request(BUY),paid,1,"REPLAY");
        test(paid.port().container().countItem(carrot)==2 && paid.port().container().countItem(cabbage)==0);
        counts(f,4,3,false);
        counts(f,0,2,true);
        f.execute(other.request(CANCEL),other,1,"OK");
        f.execute(other.request(CANCEL),other,1,"REPLAY");
        f.check(phase(other,"CANCELLED"),CANCEL);
        counts(f,4,5,false);
        counts(f,0,0,true);
        FoodCapability.expiredBefore=quote.date()+1;
        counts(f,0,5,false);
        test(KitchenTrade.single(offers(f,false),2).equals(heads));
        deny(()->KitchenTrade.choose(offers(f,false),lot,1));
        f.execute(new Request(id(102),seller,RECALL,lot,0,0,-1),null,1,"OK");
        test(f.source.countItem(carrot)==4 && f.source.countItem(cabbage)==0);
        counts(f,0,5,false);
        f.check(paid,BUY);
        f.check(other,CANCEL);
        test(f.view().balance()==6 && f.view().revenue()==6);
        FoodCapability.expiredBefore=0;
        System.out.println("PASS JVM2 original purse bought only carrot, only cabbage cancelled, carrot decay and recall isolated");
    }
}
