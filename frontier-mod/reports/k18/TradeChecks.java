package frontier;

import frontier.KitchenTrade.Quote;
import frontier.KitchenTrade.Wallet;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import static frontier.FarmMarket.*;
import static frontier.FarmMarket.Action.*;

/** Real F2 journal, vanilla inventories, wallet and receipt codecs. Fixture IDs, no world, NPC or TFC clock. */
public final class TradeChecks {
    static int checks;
    static RegistryAccess lookup;
    static Item coin,carrot;
    static DataComponentType<CompoundTag> food;
    static final UUID town=id(1),seller=id(2),lot=id(3);
    static final BlockPos work=new BlockPos(21,64,5),till=new BlockPos(6,64,6);
    static final DiningRoom.Counter kitchen=new DiningRoom.Counter(town,id(4),id(5),id(6),till.north(),till,id(7));
    static final Quote quote=new Quote(seller,work,lot,"tfc:food/carrot",1908,2,3);
    static UUID id(int i) {return new UUID(0,i);}
    static void test(boolean ok) {
        if (!ok) throw new AssertionError("check "+checks);
        checks++;
    }
    static void deny(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException|IllegalStateException|Refusal expected) {checks++;return;}
        throw new AssertionError("accepted "+checks);
    }
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var items=BuiltInRegistries.ITEM;
        var components=BuiltInRegistries.DATA_COMPONENT_TYPE;
        ((MappedRegistry<?>)items).unfreeze();
        ((MappedRegistry<?>)components).unfreeze();
        coin=Registry.register(items,ResourceLocation.parse("numismatics:spur"),new Item(new Item.Properties()));
        carrot=Registry.register(items,ResourceLocation.parse(quote.item()),new Item(new Item.Properties()));
        food=Registry.register(components,ResourceLocation.parse("tfc:food"),
                DataComponentType.<CompoundTag>builder().persistent(CompoundTag.CODEC.xmap(java.util.function.Function.identity(),
                        FoodCapability::sanitize)).build());
        FoodCapability.type=food;
        components.freeze();
        items.freeze();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    static ChestBlockEntity chest(BlockPos pos) { return new ChestBlockEntity(pos,Blocks.CHEST.defaultBlockState()); }

    static final class Counter {
        Path dir;
        ChestBlockEntity source=chest(work);
        FarmStore.Port bin=new FarmStore.Port(source,source.getPersistentData(),source::setChanged);
        Counter(Path path) { dir=path; }
        FarmStore book() {return new FarmStore(dir.resolve("f2.dat"),"fixture:kitchen",seller,lookup,Restaurant::denomination);}
        View view() { return book().view(bin); }
        Result execute(Request request,Wallet w,long day,String status) {
            var env=new FarmStore.Environment(town,work,bin,null,null,w==null?null:w.actor(),
                    w==null?null:w.port(),day,0,FreeFarmCounter.TERMS);
            Result result;
            try { result=book().execute(env,request); }
            catch (Refusal rejected) { result=new Result(rejected.getMessage(),null); }
            test(status.equals(result.status()));
            return result;
        }
        void check(Wallet w,Action action) {
            var r=book().checkKitchen(town,work,w.actor(),w.port(),w.request(RESERVE),action==RESERVE?null:w.request(action),
                    action==BUY && !w.delivered());
            test(r.action()==action && r.count()==2 && r.spur()==(action==BUY?6:0));
        }
    }

    // Only the world-dependent order transitions are supplied by these fixtures.
    static Wallet phase(Wallet w,String phase) {
        var t=w.save(lookup);
        t.putString("Phase",phase);
        var copy=KitchenTrade.read(t,lookup);
        test(copy.actor().equals(w.actor()) && copy.order().equals(w.order()) && copy.point().equals(kitchen)
                && copy.quote().equals(quote) && copy.save(lookup).equals(t));
        return copy;
    }
    static void seed(Path dir) throws Exception {
        var f=new Counter(dir);
        f.bin.data().putUUID("FrontierFarmOwner",seller);
        var vegetables=new ItemStack(carrot,6);
        var date=new CompoundTag();
        date.putLong("creation_date",quote.date());
        vegetables.set(food,date);
        f.source.setItem(0,vegetables);
        f.execute(new Request(lot,seller,STOCK,null,0,0,-1),null,0,"OK");
        var w=KitchenTrade.create(id(10),kitchen,quote);
        var other=KitchenTrade.create(id(11),kitchen,quote);
        test(!w.actor().equals(other.actor()));
        f.execute(w.request(RESERVE),w,0,"OK");
        f.execute(w.request(RESERVE),w,0,"REPLAY");
        f.execute(other.request(RESERVE),other,0,"OK");
        f.execute(w.request(CANCEL),other,0,"CONFLICT");
        test(f.view().reserved()==4 && f.view().free()==2 && f.view().balance()==0);
        f.execute(other.request(CANCEL),other,1,"CONFLICT");
        f.execute(new Request(f.view().closeId(),seller,CLOSE,null,0,0,-1),null,1,"OK");
        f.execute(other.request(CANCEL),other,1,"OK");
        f.execute(other.request(CANCEL),other,1,"REPLAY");
        f.check(phase(other,"CANCELLED"),CANCEL);
        deny(()->f.check(other,RESERVE));
        test(f.view().reserved()==2 && f.view().free()==4 && f.view().period()==1);
        var box=chest(till);
        var named=new ItemStack(coin,12);
        named.set(DataComponents.CUSTOM_NAME,Component.literal("No"));
        box.setItem(0,named);
        box.setItem(1,new ItemStack(coin,2));
        deny(()->KitchenTrade.funds(box,quote));
        box.setItem(26,new ItemStack(coin,4));
        KitchenTrade.funds(box,quote);
        test(box.getItem(0).getCount()==12 && box.getItem(1).getCount()==2 && box.getItem(26).getCount()==4);
        var reserved=phase(w,"RESERVED");
        f.check(reserved,RESERVE);
        f.execute(reserved.request(BUY),reserved,1,"NO_CHANGE");
        var drawer=FarmInventory.copy(box,27,Restaurant::denomination);
        var bag=FarmInventory.copy(reserved.port().container(),36,Restaurant::denomination);
        drawer.pay(0,bag,0,quote.total(),false);
        drawer.apply(box,drawer.changes(box,lookup),lookup);
        bag.apply(reserved.port().container(),bag.changes(reserved.port().container(),lookup),lookup);
        test(box.getItem(0).getCount()==12 && box.getItem(1).isEmpty() && box.getItem(26).isEmpty());
        var funded=phase(reserved,"FUNDED");
        test(funded.funded() && funded.reserved() && !funded.bought());
        var saved=new CompoundTag();
        saved.put("Bin",f.bin.data().copy());
        saved.put("Wallet",funded.save(lookup));
        NbtIo.writeCompressed(saved,dir.resolve("order.nbt"));
        System.out.println("PASS JVM1 reserve, exact cash, CLOSE before cancellation, paid=0 checks="+checks);
    }

    static void resume(Path dir) throws Exception {
        var saved=NbtIo.readCompressed(dir.resolve("order.nbt"),NbtAccounter.create(1<<20));
        var f=new Counter(dir);
        f.bin.data().merge(saved.getCompound("Bin"));
        var image=saved.getCompound("Wallet");
        var w=KitchenTrade.read(image,lookup);
        test(w.funded() && w.port().container().countItem(coin)==6 && f.view().reserved()==2 && f.view().balance()==0);
        f.check(w,RESERVE);
        for (String key:List.of("Order","Point","Quote","Phase","Held","Wallet","Cargo")) {
            var bad=image.copy();
            bad.remove(key);
            deny(()->KitchenTrade.read(bad,lookup));
        }
        for (String key:List.of("Farmer","Work","Lot","Item","Date","Count","Unit")) {
            var bad=image.copy();
            bad.getCompound("Quote").remove(key);
            deny(()->KitchenTrade.read(bad,lookup));
        }
        var wrong=image.copy();
        wrong.getList("Cargo",10).getCompound(0).getCompound("Stack").putInt("count",5);
        deny(()->KitchenTrade.read(wrong,lookup));
        f.execute(w.request(BUY),w,1,"OK");
        var paid=phase(w,"BOUGHT");
        f.check(paid,BUY);
        f.execute(w.request(BUY),paid,1,"REPLAY");
        f.execute(w.request(CANCEL),paid,1,"CONFLICT");
        test(f.view().balance()==6 && f.view().revenue()==6 && f.view().free()==4 && f.view().reserved()==0);
        test(paid.bought() && !paid.funded() && paid.port().container().countItem(carrot)==2 && !paid.delivered());
        deny(()->f.check(KitchenTrade.read(image,lookup),RESERVE));
        var altered=paid.save(lookup);
        altered.getCompound("Wallet").putUUID("FrontierFarm_"+seller,id(22));
        deny(()->KitchenTrade.read(altered,lookup));
        expiry(f,paid);
        var payload=paid.port().container().getItem(0);
        payload.set(DataComponents.CUSTOM_NAME,Component.literal("Changed"));
        deny(()->f.check(paid,BUY));
        test(f.view().balance()==6 && f.view().free()==0);
        System.out.println("PASS JVM2 funded purse, BUY, replay, altered cargo held, paid=6 checks="+checks);
    }

    static CompoundTag history(Path dir) throws Exception {
        try (var in=new java.io.DataInputStream(java.nio.file.Files.newInputStream(dir.resolve("f2.dat")))) {
            in.readInt(); // FarmStore verifies the checksum on every real open.
            return NbtIo.read(in,NbtAccounter.create(1<<20));
        }
    }

    static void expiry(Counter f,Wallet paid) throws Exception {
        var waiting=KitchenTrade.create(id(22),kitchen,quote);
        f.execute(waiting.request(RESERVE),waiting,1,"OK");
        var before=history(f.dir).getList("History",10);
        var wallet=paid.save(lookup);
        var source=java.nio.file.Files.readAllBytes(f.dir.resolve("f2.dat"));
        FoodCapability.expiredBefore=quote.date()+1;
        FoodCapability.disagree=true;
        deny(f::view);
        FoodCapability.disagree=false;
        test(f.view().reserved()==2 && f.view().free()==2 && f.view().revenue()==6);
        test(CourierFood.date(f.view().stock().save(lookup))==CourierFood.ROTTEN);
        f.check(KitchenTrade.read(wallet,lookup),BUY);
        f.check(waiting,RESERVE);
        test(java.util.Arrays.equals(source,java.nio.file.Files.readAllBytes(f.dir.resolve("f2.dat"))));
        f.execute(new Request(id(23),seller,RECALL,lot,0,0,-1),null,1,"CONFLICT");
        f.execute(waiting.request(CANCEL),waiting,1,"OK");
        f.execute(waiting.request(CANCEL),waiting,1,"REPLAY");
        f.check(phase(waiting,"CANCELLED"),CANCEL);
        test(f.view().reserved()==0 && f.view().free()==4 && f.view().balance()==6);
        var after=history(f.dir).getList("History",10);
        test(before.size()+1==after.size());
        for (int i=0;i<before.size();i++) test(before.get(i).equals(after.get(i)));
        f.execute(new Request(id(23),seller,RECALL,lot,0,0,-1),null,1,"OK");
        test(f.view().stock().isEmpty() && f.source.getItem(2).getCount()==4
                && CourierFood.date(f.source.getItem(2).save(lookup))==CourierFood.ROTTEN);
        f.check(paid,BUY);
        f.execute(paid.request(BUY),paid,1,"REPLAY");
        System.out.println("PASS model decay fresh -> -4, conflicting clock held, cancel and recall, prior receipts unchanged");
    }

    public static void main(String[] args) throws Exception {
        bootstrap();
        var dir=Path.of(args[1]);
        if ("seed".equals(args[0])) seed(dir); else resume(dir);
    }
}
