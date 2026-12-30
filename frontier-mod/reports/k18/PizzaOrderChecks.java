package frontier;

import frontier.FarmStore.Port;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.PizzaCargo.Slot.*;

/** Two fresh JVMs, vanilla inventories, substitute item IDs and denominations. No level, NPC or TFC clock. */
public final class PizzaOrderChecks {
    static RegistryAccess lookup;
    static Item pizza;
    static final UUID owner=id(1), cook=id(2), buyer=id(3), receipt=id(4), order=id(5);
    static UUID id(int n) { return new UUID(518,n); }
    static final BlockPos pot=new BlockPos(8,70,8),store=pot.south(2);
    static final DiningRoom.Counter point=new DiningRoom.Counter(id(6),owner,cook,id(7),pot,store,id(8));
    static final PizzaTicket.Menu menu=new PizzaTicket.Menu(point,pot.north(3),pot.east(),pot.west(2).above(),PizzaTicket.PRICE);
    static final PizzaTicket ticket=new PizzaTicket(order,buyer,receipt,menu);
    static int checks;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("case "+checks);
        checks++;
    }
    static void reject(Runnable op) {
        try { op.run(); throw new AssertionError("not denied "+checks); }
        catch (IllegalStateException|IllegalArgumentException expected) { checks++; }
    }
    static int coin(ItemStack s) { return s.is(Items.GOLD_INGOT)?2:s.is(Items.GOLD_NUGGET)?5:-1; }
    static ChestBlockEntity box() { return new ChestBlockEntity(store,Blocks.CHEST.defaultBlockState()); }

    static CompoundTag seed(PizzaOrders.Phase phase) {
        var book=new PizzaOrders(lookup);
        var r=book.new Run(ticket);
        r.phase=phase;
        var c=r.cargo;
        if (phase==PizzaOrders.Phase.READY) {
            var dish=new ItemStack(pizza);
            PizzaSale.stamp(dish,ticket);
            r.slot=2;
            r.work=(CompoundTag)dish.save(lookup);
        } else if (phase!=PizzaOrders.Phase.PICKUP && phase!=PizzaOrders.Phase.HELD) {
            c.put(PEEL,new ItemStack(Items.WOODEN_SHOVEL));
            c.put(LOG,new ItemStack(Items.OAK_LOG));
            c.put(KNIFE,new ItemStack(Items.IRON_SWORD));
            if (phase==PizzaOrders.Phase.RETURN) c.put(DISH,new ItemStack(pizza));
            else {
                c.put(SLICE,new ItemStack(Items.BREAD));
                if (phase!=PizzaOrders.Phase.MIX) c.put(BASE,new ItemStack(Items.BREAD));
                if (phase==PizzaOrders.Phase.BAKE) c.put(SAUCE,new ItemStack(Items.BEETROOT));
                else r.work.putString("Part",phase==PizzaOrders.Phase.MIX?"BASE":"SAUCE");
            }
        }
        var root=book.save(new CompoundTag(),lookup);
        ((ListTag)root.get("Orders")).add(r.write());
        return root;
    }

    static void write(Path file) throws Exception {
        var n=new CompoundTag();
        for (var phase:PizzaOrders.Phase.values()) n.put(phase.name(),seed(phase));
        var shelf=seed(PizzaOrders.Phase.READY);
        shelf.getList("Orders",10).getCompound(0).putInt("Slot",PizzaKeeping.CHEST);
        n.put("Shelf",shelf);
        var vessel=seed(PizzaOrders.Phase.READY);
        vessel.getList("Orders",10).getCompound(0).putBoolean("Vessel",true);
        n.put("Vessel",vessel);
        var chest=box();
        var dish=new ItemStack(pizza);
        PizzaSale.stamp(dish,ticket);
        chest.setItem(2,dish);
        chest.setItem(3,new ItemStack(Items.GOLD_NUGGET,16));
        chest.getPersistentData().put(DiningRoom.KEY,point.write());
        chest.getPersistentData().put(PizzaTicket.ACTIVE,seed(PizzaOrders.Phase.READY).getList("Orders",10).getCompound(0));
        n.put("Chest",chest.saveCustomOnly(lookup));
        Files.createDirectories(file.getParent());
        NbtIo.writeCompressed(n,file);
    }

    static void storage(CompoundTag n,Path file) {
        for (var key:List.of("Vessel","Shelf")) {
            var root=n.getCompound(key);
            var held=PizzaOrders.load(root,lookup);
            var ready=held.find(ticket);
            check(!held.quarantined() && held.byCook(cook)==null && held.waiting(store).size()==1);
            check(ready.packed==key.equals("Vessel") && held.shelfOccupied(store.north())==key.equals("Shelf"));
            check(root.equals(held.save(new CompoundTag(),lookup)));
            var wrong=root.copy();
            wrong.getList("Orders",10).getCompound(0).putInt("Slot",PizzaKeeping.LIMIT);
            check(PizzaOrders.load(wrong,lookup).quarantined());
        }
        var invalid=n.getCompound("Shelf").copy();
        invalid.getList("Orders",10).getCompound(0).putBoolean("Vessel",true);
        check(PizzaOrders.load(invalid,lookup).quarantined());
        var places=new java.util.HashSet<BlockPos>();
        for (int i=PizzaKeeping.CHEST;i<PizzaKeeping.FRIDGE;i++) {
            var pos=PizzaKeeping.shelf(store,i);
            check(places.add(pos) && pos.distManhattan(store)==1);
        }
        reject(()->PizzaKeeping.shelf(store,26));
        reject(()->PizzaKeeping.shelf(store,PizzaKeeping.LIMIT));
        var dish=new ItemStack(pizza);
        PizzaSale.stamp(dish,ticket);
        var fridge=new ItemStackHandler(9);
        var claimed=new java.util.HashMap<Integer,UUID>();
        for (int i=0;i<36;i++) {
            int key=PizzaKeeping.FRIDGE+i;
            check(PizzaKeeping.inner(key)==i%9 && PizzaKeeping.shelf(store,key).equals(
                    PizzaKeeping.shelf(store,PizzaKeeping.CHEST+i/9)));
        }
        check(PizzaKeeping.vacant(fridge,PizzaKeeping.FRIDGE,claimed)==PizzaKeeping.FRIDGE);
        fridge.setStackInSlot(7,new ItemStack(Items.STONE));
        check(PizzaKeeping.vacant(fridge,PizzaKeeping.FRIDGE,claimed)==-1);
        fridge.setStackInSlot(7,ItemStack.EMPTY);
        for (int i=0;i<9;i++) {
            var t=new PizzaTicket(id(110+i),id(120+i),id(130+i),menu);
            var pie=new ItemStack(pizza);
            PizzaSale.stamp(pie,t);
            fridge.setStackInSlot(i,pie);
            claimed.put(PizzaKeeping.FRIDGE+i,t.receipt());
            check(PizzaKeeping.vacant(fridge,PizzaKeeping.FRIDGE,claimed)==(i==8?-1:PizzaKeeping.FRIDGE+i+1));
        }
        fridge.setStackInSlot(3,ItemStack.EMPTY);
        check(PizzaKeeping.vacant(fridge,PizzaKeeping.FRIDGE,claimed)==-1);
        claimed.remove(PizzaKeeping.FRIDGE+3);
        check(PizzaKeeping.vacant(fridge,PizzaKeeping.FRIDGE,claimed)==PizzaKeeping.FRIDGE+3);
        var inv=new ItemStackHandler(4);
        check(PizzaKeeping.pack(inv,dish.copy()) && PizzaSale.labelled(inv.getStackInSlot(0),receipt));
        check(!PizzaKeeping.pack(inv,dish.copy()) && inv.getStackInSlot(0).getCount()==1);
        var invalidSlot=new ItemStackHandler(4) {
            @Override public boolean isItemValid(int slot,ItemStack item) { return false; }
        };
        check(!PizzaKeeping.pack(invalidSlot,dish.copy()) && invalidSlot.getStackInSlot(0).isEmpty());
        var made=(CompoundTag)dish.save(lookup);
        var food=new CompoundTag();
        var traits=new ListTag();
        traits.add(StringTag.valueOf("firmalife:oven_baked"));
        food.put("traits",traits);
        food.putLong("creation_date",1234);
        made.getCompound("components").put("tfc:food",food);
        var shelf=made.copy();
        var adapted=shelf.getCompound("components").getCompound("tfc:food");
        adapted.putLong("creation_date",1450);
        check(PizzaKeeping.sameFood(made,shelf,java.util.Set.of()));
        adapted.getList("traits",8).add(StringTag.valueOf("shelf"));
        check(PizzaKeeping.sameFood(made,shelf,java.util.Set.of("shelf")));
        check(!PizzaKeeping.sameFood(made,shelf,java.util.Set.of()));
        adapted.getList("traits",8).remove(0);
        check(!PizzaKeeping.sameFood(made,shelf,java.util.Set.of("shelf")));
        check(traits.size()==1 && food.getLong("creation_date")==1234);
        var box=box();
        var bag=new SimpleContainer(36);
        var till=new Port(box,box.getPersistentData(),box::setChanged);
        var player=new Port(bag,new CompoundTag(),()->{});
        var folder=file.resolveSibling(file.getFileName()+".shelf-sales");
        var second=new PizzaTicket(id(90),id(91),id(92),menu);
        var other=new ItemStack(pizza);
        PizzaSale.stamp(other,second);
        box.setItem(2,other);
        class Sale {
            void run() {
                PizzaSale.pay(ticket,buyer,receipt,menu.price(),till,player,lookup,PizzaOrderChecks::coin,folder,
                        stack->stack.is(pizza),()->check(PizzaSale.labelled(inv.extractItem(0,1,false),receipt)),
                        image->inv.extractItem(0,1,true));
            }
        }
        var sale=new Sale();
        reject(sale::run);
        check(inv.getStackInSlot(0).getCount()==1 && Files.notExists(folder));
        bag.setItem(0,new ItemStack(Items.GOLD_NUGGET,menu.price()));
        sale.run();
        check(inv.getStackInSlot(0).isEmpty() && bag.countItem(pizza)==1 && box.countItem(Items.GOLD_NUGGET)==menu.price());
        check(PizzaSale.labelled(box.getItem(2),second.receipt()));
        inv.setStackInSlot(0,dish.copy());
        bag.setItem(1,new ItemStack(Items.GOLD_NUGGET,menu.price()));
        reject(sale::run);
        check(inv.getStackInSlot(0).getCount()==1 && bag.countItem(pizza)==1 && bag.countItem(Items.GOLD_NUGGET)==menu.price());
    }

    static void multiple(CompoundTag n) {
        var chest=box();
        chest.loadCustomOnly(n.getCompound("Chest"),lookup);
        var book=PizzaOrders.load(n.getCompound("READY"),lookup);
        book.migrate(chest);
        var data=chest.getPersistentData();
        check(!data.contains(PizzaTicket.ACTIVE) && data.getCompound(PizzaOrders.STORED).size()==1);
        check(book.consistent(chest) && book.find(ticket).onTray(chest));
        var second=new PizzaTicket(id(50),id(51),id(52),menu);
        var third=new PizzaTicket(id(60),id(61),id(62),menu);
        var root=book.save(new CompoundTag(),lookup);
        var orders=root.getList("Orders",10);
        var next=seed(PizzaOrders.Phase.PICKUP).getList("Orders",10).getCompound(0);
        next.put("Ticket",second.write());
        orders.add(next);
        data.put(PizzaTicket.ACTIVE,next.copy());
        var cooking=PizzaOrders.load(root,lookup);
        check(!cooking.quarantined() && cooking.byCook(cook)==cooking.find(second) && cooking.consistent(chest));
        var run=cooking.find(second);
        var dish=new ItemStack(pizza);
        // 111801-0a85: adding the test dish without updating the pickup witness must fail.
        run.cargo.put(DISH,dish);
        check(!cooking.consistent(chest) && cooking.find(ticket).onTray(chest));
        reject(run::validate);
        run.phase=PizzaOrders.Phase.RETURN;
        reject(run::validate);
        chest.setItem(8,new ItemStack(Items.WOODEN_SHOVEL));
        run.cargo.put(PEEL,chest.removeItemNoUpdate(8));
        run.validate();
        check(!cooking.consistent(chest));
        run.saveTo(chest);
        check(cooking.consistent(chest) && chest.getItem(8).isEmpty()
                && cooking.waiting(store).stream().allMatch(r->r.onTray(chest)));
        var staged=PizzaOrders.load(cooking.save(new CompoundTag(),lookup),lookup);
        check(!staged.quarantined() && staged.consistent(chest)
                && staged.find(second).phase==PizzaOrders.Phase.RETURN && staged.find(second).cargo.has(PEEL));
        chest.setItem(8,run.cargo.get(PEEL));
        run.cargo=new PizzaCargo();
        PizzaSale.stamp(dish,second);
        chest.setItem(4,dish);
        run.phase=PizzaOrders.Phase.READY;
        run.slot=4;
        run.work=(CompoundTag)dish.save(lookup);
        run.saveTo(chest);
        check(cooking.byCook(cook)==null && cooking.waiting(store).size()==2 && !data.contains(PizzaTicket.ACTIVE));
        check(cooking.consistent(chest) && cooking.find(ticket).onTray(chest) && run.onTray(chest));
        var pair=cooking.save(new CompoundTag(),lookup);
        var damaged=pair.copy();
        damaged.getList("Orders",10).getCompound(1).putInt("Slot",2);
        check(PizzaOrders.load(damaged,lookup).quarantined());
        var withThird=pair.copy();
        next.put("Ticket",third.write());
        withThird.getList("Orders",10).add(next);
        data.put(PizzaTicket.ACTIVE,next.copy());
        var restored=PizzaOrders.load(withThird,lookup);
        check(restored.consistent(chest) && restored.find(third)==restored.byCook(cook));
        var sameBuyer=withThird.copy();
        sameBuyer.getList("Orders",10).getCompound(2).getCompound("Ticket").putUUID("Buyer",buyer);
        check(PizzaOrders.load(sameBuyer,lookup).quarantined());
        var missing=chest.removeItemNoUpdate(4);
        check(!restored.find(second).onTray(chest) && restored.find(ticket).onTray(chest));
        chest.setItem(4,missing);
        restored.find(second).finish(chest);
        check(restored.find(second)==null && restored.consistent(chest) && restored.find(ticket).onTray(chest));
        check(restored.find(third).matches(chest) && data.getCompound(PizzaOrders.STORED).size()==1);
        restored.find(ticket).finish(chest);
        check(restored.consistent(chest) && !data.contains(PizzaOrders.STORED) && restored.find(third).matches(chest));
        restored.find(third).finish(chest);
        check(restored.consistent(chest) && !restored.owes(cook) && !data.contains(PizzaTicket.ACTIVE));
        data.put(PizzaOrders.STORED,second.write());
        check(!restored.consistent(chest));
    }

    static void read(Path file) throws Exception {
        var n=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var chest=box();
        chest.loadCustomOnly(n.getCompound("Chest"),lookup);
        for (var phase:PizzaOrders.Phase.values()) {
            var root=n.getCompound(phase.name());
            var book=PizzaOrders.load(root,lookup);
            check(!book.quarantined() && root.equals(book.save(new CompoundTag(),lookup)));
            var r=book.find(ticket);
            if (phase==PizzaOrders.Phase.READY) {
                check(r!=null && book.at(store)==null && book.byCook(cook)==null && book.owes(cook));
                check(book.waiting(store).size()==1 && book.consistent(chest) && r.onTray(chest));
                continue;
            }
            check(r!=null && r.phase==phase && r.ticket.equals(ticket) && book.at(store)==r);
            check(r.matches(chest)==(phase==PizzaOrders.Phase.READY));
        }
        // A missing or swapped serving must be rejected before the non-empty stack codec or TFC clock.
        storage(n,file);
        multiple(n);
        var ready=PizzaOrders.load(n.getCompound("READY"),lookup).find(ticket);
        var original=chest.removeItemNoUpdate(2);
        check(!ready.expired(null,chest));
        chest.setItem(2,new ItemStack(pizza));
        check(!ready.expired(null,chest));
        var other=new PizzaTicket(id(10),buyer,id(11),menu);
        PizzaSale.stamp(chest.getItem(2),other);
        check(!ready.expired(null,chest));
        chest.setItem(2,original.copyWithCount(2));
        check(!ready.expired(null,chest));
        chest.setItem(2,original);
        for (String key:List.of("Buyer","Menu","Order","Receipt")) {
            var broken=n.getCompound("READY").copy();
            broken.getList("Orders",10).getCompound(0).getCompound("Ticket").remove(key);
            var held=PizzaOrders.load(broken,lookup);
            check(held.quarantined() && held.save(new CompoundTag(),lookup).equals(broken));
        }
        var duplicate=n.getCompound("MIX").copy();
        duplicate.getList("Orders",10).add(n.getCompound("SAUCE").getList("Orders",10).get(0));
        check(PizzaOrders.load(duplicate,lookup).quarantined());
        var bad=n.getCompound("RETURN").copy();
        bad.getList("Orders",10).getCompound(0).getCompound("Cargo").remove("DISH");
        check(PizzaOrders.load(bad,lookup).quarantined());
        reject(()->new PizzaTicket.Menu(point,pot,store,pot.west().above(),12));
        reject(()->new PizzaTicket.Menu(point,pot,pot.east(),pot.above(),12));
        reject(()->new PizzaTicket.Menu(point,pot,pot.east(8),pot.west().above(),12));
        var pantry=new Port(chest,chest.getPersistentData(),chest::setChanged);
        var player=new SimpleContainer(36);
        var bag=new Port(player,new CompoundTag(),()->{});
        Path folder=file.resolveSibling(file.getFileName()+".sales");
        var prior=chest.saveCustomOnly(lookup);
        int price=ticket.menu().price();
        class Pay {
            void run(UUID who,UUID bill,int amount,boolean fresh) {
                PizzaSale.pay(ticket,who,bill,amount,pantry,2,bag,lookup,PizzaOrderChecks::coin,folder,
                        stack->fresh && stack.is(pizza),()->{});
            }
        }
        check(PizzaPrice.cost(12,6)==564 && price==48);
        check(PizzaPrice.cost(12,6)<=12*price && PizzaPrice.cost(12,6)>12*(price-PizzaPrice.UNIT));
        check(PizzaPrice.cost(12,12)>12*price && PizzaPrice.cost(12,4)<12*price);
        check(PizzaPrice.cost(4,2)-PizzaPrice.cost(3,2)==PizzaPrice.SAUCE_BATCH+PizzaPrice.FUEL_AND_WEAR);
        check(PizzaPrice.cost(5,3)-PizzaPrice.cost(4,3)==PizzaPrice.BASE_BATCH+PizzaPrice.SLICE+PizzaPrice.FUEL_AND_WEAR);
        reject(()->PizzaPrice.cost(0,1));
        var pay=new Pay();
        reject(()->pay.run(buyer,receipt,price,true));
        player.setItem(0,new ItemStack(Items.GOLD_INGOT,1));
        reject(()->pay.run(owner,receipt,price,true));
        reject(()->pay.run(buyer,order,price,true));
        reject(()->pay.run(buyer,receipt,price+1,true));
        reject(()->pay.run(buyer,receipt,price,false));
        for (int i=1;i<36;i++) player.setItem(i,new ItemStack(Items.STONE,64));
        reject(()->pay.run(buyer,receipt,price,true));
        check(prior.equals(chest.saveCustomOnly(lookup)) && Files.notExists(folder));
        player.clearContent();
        player.setItem(0,new ItemStack(Items.GOLD_INGOT,1));
        pay.run(buyer,receipt,price,true);
        check(chest.getItem(2).isEmpty() && player.countItem(pizza)==1);
        check(FarmInventory.copy(player,36,PizzaOrderChecks::coin).balance(0)==64-price);
        check(FarmInventory.copy(chest,27,PizzaOrderChecks::coin).balance(0)==16+price);
        check(pantry.data().getCompound(PizzaSale.LAST).equals(bag.data().get(PizzaSale.LAST))
                && receipt.equals(bag.data().getCompound(PizzaSale.LAST).getUUID("Receipt")));
        reject(()->pay.run(buyer,receipt,price,true));
        // Simulate a split save with old chunk + old wallet and durable sale fence.
        player.clearContent();
        player.setItem(0,new ItemStack(Items.GOLD_INGOT,1));
        chest.loadCustomOnly(prior,lookup);
        reject(()->pay.run(buyer,receipt,price,true));
        check(player.countItem(pizza)==0 && player.countItem(Items.GOLD_INGOT)==1 && chest.getItem(2).is(pizza));
        check(Files.readString(folder.resolve(order+"-0.sale")).equals(buyer+" "+receipt));
        System.out.println("Pizza checks "+checks+" phases=7 change="+(64-price)+" split=blocked buyer=bound");
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var registry=BuiltInRegistries.ITEM;
        ((MappedRegistry<?>)registry).unfreeze();
        pizza=Registry.register(registry,ResourceLocation.parse(KitchenPizza.COOKED),new Item(new Item.Properties()));
        registry.freeze();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (args[0].equals("seed")) write(Path.of(args[1]));
        else read(Path.of(args[1]));
    }
}
