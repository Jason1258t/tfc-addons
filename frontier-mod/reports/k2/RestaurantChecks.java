package frontier;

import frontier.FarmStore.Port;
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
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** Inventory and journal tests only. Game items and the NeoForge Finish event belong to RestaurantK2. */
public final class RestaurantChecks {
    static HolderLookup.Provider lookup;
    static final UUID MEAL=id(1), FIRST=id(2), SECOND=id(3), A=id(4), B=id(5);
    static UUID id(int n) { return new UUID(72,n); }
    static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
    static void denied(Runnable action) {
        try { action.run(); throw new AssertionError("expected refusal"); }
        catch (IllegalStateException | IllegalArgumentException expected) {}
    }
    static int coins(ItemStack s) {
        return s.is(Items.EMERALD) ? 5 : s.is(Items.GOLD_INGOT) ? 4 : -1;
    }
    static Port diner() {
        return new Port(new SimpleContainer(36),new CompoundTag(),()->{});
    }
    static ChestBlockEntity chest() {
        return new ChestBlockEntity(new BlockPos(1625,200,1607),Blocks.CHEST.defaultBlockState());
    }
    static ItemStack soup(String name) {
        var item=new ItemStack(Items.MUSHROOM_STEW);
        item.set(DataComponents.CUSTOM_NAME,Component.literal(name));
        return item;
    }
    static RestaurantCounter counter(ChestBlockEntity c,Path file) {
        return new RestaurantCounter(MEAL,new Port(c,c.getPersistentData(),c::setChanged),lookup,
                file.resolveSibling(file.getFileName()+".guard"),RestaurantChecks::coins,
                i->i.is(Items.MUSHROOM_STEW),i->i.is(Items.BOWL));
    }
    static void prepare(ChestBlockEntity c) {
        var image=FarmInventory.copy(c,27,RestaurantChecks::coins);
        image.put(soup("K1-1"),0,1);
        image.put(soup("K1-2"),1,2);
        var changes=image.changes(c,lookup);
        image.apply(c,changes,lookup);
        RestaurantCounter.prepare(c.getPersistentData(),MEAL,changes);
    }
    static void seed(Path file) throws Exception {
        var c=chest();
        prepare(c);
        var v=counter(c,file);
        denied(v::menu);
        c.setItem(0,soup("different"));
        denied(v::open);
        c.setItem(0,soup("K1-1"));
        check(v.open().available()==2 && v.menu().price()==6,"open");
        var first=diner();
        denied(()->v.transact(first,FIRST,A,false));
        first.container().setItem(3,new ItemStack(Items.GOLD_INGOT));
        var old=c.saveCustomOnly(lookup);
        denied(()->v.transact(first,FIRST,A,false));
        check(c.saveCustomOnly(lookup).equals(old) && first.container().countItem(Items.GOLD_INGOT)==1,"no change");
        c.setItem(24,new ItemStack(Items.EMERALD,2));
        var full=diner();
        for (int i=0;i<36;i++) full.container().setItem(i,new ItemStack(Items.EMERALD,64));
        denied(()->v.transact(full,FIRST,A,false));
        check(v.menu().available()==2 && full.container().countItem(Items.EMERALD)==2304,"full backpack");
        var initial=c.saveCustomOnly(lookup);
        check(v.transact(first,FIRST,A,false).equals("OK"),"first");
        check(c.countItem(Items.GOLD_INGOT)==1 && c.countItem(Items.EMERALD)==0
                && first.container().countItem(Items.EMERALD)==2 && v.menu().sold()==1,"change");
        var meal=first.container().getItem(1);
        check(meal.is(Items.MUSHROOM_STEW) && meal.getHoverName().getString().equals("K1-1"),"named dish");
        var root=new CompoundTag();
        root.put("Before",initial);
        root.put("Pantry",c.saveCustomOnly(lookup));
        root.put("First",first.data().copy());
        root.put("Dish",meal.save(lookup));
        NbtIo.writeCompressed(root,file);
        System.out.println("PASS JVM1 altered portion, no money, no change, full bag, 8 minus 2, named dish and chest NBT");
    }
    static void reload(Path file) throws Exception {
        var saved=NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap());
        var c=chest();
        c.loadCustomOnly(saved.getCompound("Pantry"),lookup);
        var v=counter(c,file);
        var first=new Port(new SimpleContainer(36),saved.getCompound("First"),()->{});
        first.container().setItem(0,new ItemStack(Items.EMERALD,2));
        var dish=ItemStack.parse(lookup,saved.getCompound("Dish")).orElseThrow();
        first.container().setItem(1,dish);
        var second=diner();
        second.container().setItem(0,new ItemStack(Items.EMERALD,6));
        check(v.transact(first,FIRST,A,false).equals("REPLAY"),"first replay");
        denied(()->v.transact(second,SECOND,A,false));
        denied(()->v.transact(second,SECOND,A,true));
        first.container().setItem(2,new ItemStack(Items.BOWL));
        denied(()->v.transact(first,FIRST,A,true));
        first.container().removeItemNoUpdate(2);
        RestaurantCounter.eaten(first.data(),dish);
        denied(()->v.transact(first,FIRST,A,true));
        first.container().setItem(1,new ItemStack(Items.BOWL));
        check(v.transact(first,FIRST,A,true).equals("OK") && v.transact(first,FIRST,A,true).equals("REPLAY")
                && v.menu().returned()==1 && c.countItem(Items.BOWL)==1,"one bowl");
        check(v.transact(second,SECOND,B,false).equals("OK"),"second");
        var secondDish=second.container().getItem(0);
        check(secondDish.getHoverName().getString().equals("K1-2"),"second dish");
        RestaurantCounter.eaten(second.data(),secondDish);
        second.container().setItem(0,new ItemStack(Items.BOWL));
        check(v.transact(second,SECOND,B,true).equals("OK"),"second bowl");
        denied(()->v.transact(first,FIRST,id(42),false));
        check(v.menu().equals(new Restaurant.Menu(0,6,2,2)) && c.countItem(Items.BOWL)==2
                && c.countItem(Items.GOLD_INGOT)==1 && c.countItem(Items.EMERALD)==6
                && first.container().countItem(Items.EMERALD)==2 && second.container().isEmpty(),"balanced");
        System.out.println("PASS JVM2 foreign and repeat, no bowl before eating, no phantom bowl, two returned, revenue 12 + initial 2");
        var stale=chest();
        stale.loadCustomOnly(saved.getCompound("Before"),lookup);
        var old=counter(stale,file);
        second.container().setItem(0,new ItemStack(Items.EMERALD,6));
        denied(()->old.transact(second,SECOND,id(80),false));
        check(stale.countItem(Items.MUSHROOM_STEW)==2 && second.container().countItem(Items.EMERALD)==6,"fence");
        var pending=chest();
        pending.loadCustomOnly(saved.getCompound("Pantry"),lookup);
        pending.getPersistentData().getCompound(RestaurantCounter.KEY).putUUID("Pending",A);
        denied(()->counter(pending,file));
        denied(()->counter(chest(),file));
        System.out.println("PASS stale chunk with fresh UUID, pending transfer and missing stamp denied");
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
