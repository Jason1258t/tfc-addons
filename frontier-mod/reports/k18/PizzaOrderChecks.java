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

    static void read(Path file) throws Exception {
        var n=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var chest=box();
        chest.loadCustomOnly(n.getCompound("Chest"),lookup);
        for (var phase:PizzaOrders.Phase.values()) {
            var root=n.getCompound(phase.name());
            var book=PizzaOrders.load(root,lookup);
            check(!book.quarantined() && root.equals(book.save(new CompoundTag(),lookup)));
            var r=book.byCook(cook);
            check(r!=null && r.phase==phase && r.ticket.equals(ticket) && book.at(store)==r);
            check(r.matches(chest)==(phase==PizzaOrders.Phase.READY));
        }
        // A missing or swapped serving must be rejected before the non-empty stack codec or TFC clock.
        var ready=PizzaOrders.load(n.getCompound("READY"),lookup).at(store);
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
