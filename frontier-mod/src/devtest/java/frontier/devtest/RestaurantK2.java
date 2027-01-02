package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.Restaurant;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Disposable stand only. Call after K1 delivered both real servings and before detaching its employer. */
public final class RestaurantK2 {
    private RestaurantK2() {}
    private static Item item(String id) { return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow(); }
    private static void require(boolean ok,String message) { if (!ok) throw new AssertionError("K2 "+message); }
    private static void denied(Runnable call) {
        try { call.run(); } catch (IllegalArgumentException | IllegalStateException expected) { return; }
        throw new AssertionError("K2 expected refusal");
    }

    static final class Diner extends FakePlayer {
        Diner(ServerLevel level,GameProfile profile) { super(level,profile); }
        Diner(ServerLevel level,int n,BlockPos store) {
            super(level,new GameProfile(new UUID(72,n),"FrontierDiner"+n));
            setPos(Vec3.atBottomCenterOf(store.south()));
        }
        void eatSoup(Item soup, Item bowl) {
            var inv=getInventory();
            int slot=-1;
            for (int i=0;i<9;i++) if (inv.getItem(i).is(soup)) slot=i;
            require(slot>=0 && inv.countItem(soup)==1 && inv.countItem(bowl)==0,"one meal");
            inv.selected=slot;
            getFoodData().setFoodLevel(4);
            var held=getMainHandItem();
            require(held.save(registryAccess()).toString().contains("tfc:ceramic/bowl"),"lost bowl component");
            held.use(serverLevel(),this,InteractionHand.MAIN_HAND);
            require(isUsingItem(),"cannot start meal");
            // Skip the elapsed animation only; completeUsingItem posts NeoForge Finish with the original stack.
            completeUsingItem();
            require(inv.countItem(soup)==0 && inv.countItem(bowl)==1,"TFC did not return one bowl");
        }
    }

    public static String check(ServerPlayer owner, UUID meal, BlockPos store) {
        var level=owner.serverLevel();
        var c=(ChestBlockEntity)level.getBlockEntity(store);
        var spur=item("numismatics:spur");
        var bevel=item("numismatics:bevel");
        var soup=item("tfc:food/vegetables_soup");
        var bowl=item("tfc:ceramic/bowl");
        require(c!=null && c.countItem(soup)==2 && c.countItem(spur)==0 && c.countItem(bevel)==0
                && c.countItem(bowl)==0 && c.getItem(24).isEmpty(),"initial stock");
        var original=owner.position();
        var first=new Diner(level,1,store);
        var second=new Diner(level,2,store);
        var a=new UUID(72,3);
        var b=new UUID(72,4);
        try {
            owner.setPos(Vec3.atBottomCenterOf(store.east()));
            first.getInventory().setItem(3,new ItemStack(bevel));
            second.getInventory().setItem(3,new ItemStack(spur,6));
            denied(()->Restaurant.open(first,meal));
            denied(()->Restaurant.menu(first,meal));
            require(Restaurant.open(owner,meal).available()==2 && Restaurant.menu(first,meal).price()==6,"open");
            denied(()->Restaurant.buy(first,meal,a));
            require(c.countItem(soup)==2 && first.getInventory().countItem(bevel)==1,"leak on missing change");
            c.setItem(24,new ItemStack(spur,2));
            first.setPos(Vec3.atBottomCenterOf(store.south(9)));
            denied(()->Restaurant.buy(first,meal,a));
            first.setPos(Vec3.atBottomCenterOf(store.south()));
            require("OK".equals(Restaurant.buy(first,meal,a)),"sale");
            denied(()->Restaurant.returnBowl(first,meal,a));
            denied(()->Restaurant.buy(second,meal,a));
            // An identical NBT copy on the original spot is still a different counter.
            var clone=new ChestBlockEntity(store,c.getBlockState());
            clone.loadCustomOnly(c.saveCustomOnly(level.registryAccess()),level.registryAccess());
            level.setBlockEntity(clone);
            try {
                require(level.getBlockEntity(store)==clone,"counter swap");
                denied(()->Restaurant.buy(first,meal,a));
                denied(()->Restaurant.buy(second,meal,b));
                require(clone.countItem(soup)==1 && clone.countItem(bevel)==1,"clone changed");
            } finally {
                c.clearRemoved();
                level.setBlockEntity(c);
            }
            require("REPLAY".equals(Restaurant.buy(first,meal,a)) && c.countItem(soup)==1 && c.countItem(bevel)==1
                    && c.countItem(spur)==0 && first.getInventory().countItem(spur)==2
                    && first.getInventory().countItem(bevel)==0 && second.getInventory().countItem(spur)==6,"sale replay");
            first.eatSoup(soup,bowl);
            denied(()->Restaurant.returnBowl(second,meal,a));
            require("OK".equals(Restaurant.returnBowl(first,meal,a)) && "REPLAY".equals(Restaurant.returnBowl(first,meal,a))
                    && first.getInventory().countItem(bowl)==0 && c.countItem(bowl)==1,"bowl replay");
            require("OK".equals(Restaurant.buy(second,meal,b)),"exact price");
            second.eatSoup(soup,bowl);
            require("OK".equals(Restaurant.returnBowl(second,meal,b)),"bowl two");
            denied(()->Restaurant.buy(first,meal,new UUID(72,5)));
            var done=Restaurant.menu(first,meal);
            var needs=Restaurant.needs(owner,meal);
            require(done.sold()==2 && done.returned()==2 && done.available()==0 && c.countItem(soup)==0
                    && c.countItem(bowl)==2 && c.countItem(bevel)==1 && c.countItem(spur)==6
                    && first.getInventory().countItem(spur)==2 && second.getInventory().countItem(spur)==0
                    && second.getInventory().countItem(bowl)==0 && needs.carrots()==2 && needs.cabbage()==1
                    && needs.logs()==1 && needs.bowls()==0,"final ledger");
            return "K2 PASS sales=2 gross=12 change=2 till=14 eaten=2 bowls=2 stock=0 swapped=blocked replay=stable";
        } finally {
            owner.setPos(original);
        }
    }
}
