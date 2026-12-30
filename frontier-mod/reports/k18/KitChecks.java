package frontier;

import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.items.ItemStackHandler;
import static frontier.MailChecks.*;
import static frontier.PizzaOrderChecks.*;
import static frontier.MailKit.*;
import static frontier.MailBag.Load;

/** Inventory and server-side decisions only. No NPC, modded vehicle or stand is booted. */
public final class KitChecks {
    static void seed(Path path) throws Exception {
        var paper=new ItemStack(Items.PAPER,32);
        var stone=new ItemStack(Items.STONE,64);
        var cart=new SimpleContainer(5);
        var cartLimit=cart(Kind.HAND_CART,cart,paper,stone);
        check(cartLimit.kind()==Kind.HAND_CART && cartLimit.units()==320);
        cart.setItem(0,stone);
        check(cart(Kind.SUPPLY_CART,cart,paper,stone).units()==256);
        check(cart(Kind.BACKPACK,cart,paper,stone)==HANDS);
        var pack=new ItemStackHandler(3);
        pack.setStackInSlot(2,paper);
        var packLimit=pack(pack,paper,stone);
        check(packLimit.kind()==Kind.BACKPACK && packLimit.units()==128 && pack.getStackInSlot(0).isEmpty()
                && pack.getStackInSlot(2)==paper && paper.getCount()==32);
        var filtered=new ItemStackHandler(2) {
            @Override public ItemStack insertItem(int slot,ItemStack stack,boolean simulate) {
                check(simulate);
                return slot==0?stack:super.insertItem(slot,stack,simulate);
            }
        };
        check(pack(filtered,paper,stone)==HANDS && filtered.getStackInSlot(1).isEmpty());
        pack.setStackInSlot(0,stone);
        check(pack(pack,paper,stone)==HANDS);
        check(capacity(Kind.HAND_CART,2,(i,s)->i==0,paper,stone)==HANDS);
        check(capacity(Kind.HAND_CART,2,(i,s)->i==0?s==stone:s==paper,paper,stone).units()==128);
        check(capacity(Kind.SUPPLY_CART,2,(i,s)->s==paper,paper,stone)==HANDS);
        var first=new Load(40,Long.MAX_VALUE);
        var extra=new Load(35,Long.MAX_VALUE);
        var bag=new Capacity(Kind.BAG,64);
        check(!MailBag.fits(first,extra,10,HANDS,20));
        check(!MailBag.fits(first,extra,10,bag,20) && MailBag.fits(first,extra,10,packLimit,0));
        check(MailBag.fits(first,new Load(24,Long.MAX_VALUE),10,bag,0));
        check(!MailBag.fits(first,new Load(89,Long.MAX_VALUE),10,packLimit,20));
        check(!MailBag.fits(first,new Load(24,1400),10,bag,20));
        check(!MailBag.fits(first,new Load(24,1440),10,bag,0));
        check(MailBag.fits(first,new Load(24,1440),10,bag,20));
        var n=new CompoundTag();
        for (int i=0;i<30;i++) {
            check(skill(n)==Math.min(i,20));
            check(pace(skill(n))>=.64 && pace(skill(n))<=.72 && pace(i+1)>=pace(i));
            check(margin(16,i+1)<=margin(16,i));
            delivered(n);
        }
        check(pace(0)<pace(20) && margin(10,0)>margin(10,20));
        var inv=new SimpleContainer(27);
        var bundle=new ItemStack(Items.BUNDLE);
        check(wearable(bundle)==Kind.BAG && wearable(paper)==Kind.HANDS);
        reject(()->exchange(inv,n,owner,paper,true));
        check(exchange(inv,n,owner,bundle,true).isEmpty() && inv.getItem(26)==bundle);
        reject(()->exchange(inv,n,buyer,ItemStack.EMPTY,false));
        reject(()->exchange(inv,n,owner,stone,false));
        reject(()->exchange(inv,n,owner,new ItemStack(Items.BUNDLE),true));
        check(issued(n,owner) && !issued(n,buyer));
        n.put("Equipment",inv.getItem(26).save(lookup));
        NbtIo.writeCompressed(n,path);
    }

    static void read(Path path) throws Exception {
        var n=NbtIo.readCompressed(path,NbtAccounter.create(1<<20));
        var inv=new SimpleContainer(27);
        inv.setItem(26,ItemStack.parse(lookup,n.getCompound("Equipment")).orElseThrow());
        check(skill(n)==20 && issued(n,owner));
        var returned=exchange(inv,n,owner,ItemStack.EMPTY,false);
        check(returned.is(Items.BUNDLE) && returned.getCount()==1 && inv.isEmpty() && !issued(n,owner));
        reject(()->exchange(inv,n,owner,ItemStack.EMPTY,false));
        check(skill(n)==20);
        n.putInt(SENT,Integer.MIN_VALUE);
        check(skill(n)==0);
        n.putInt(SENT,Integer.MAX_VALUE);
        check(skill(n)==20);
    }

    public static void main(String[] args) throws Exception {
        MailChecks.bootstrap();
        if (args[0].equals("seed")) seed(Path.of(args[1])); else read(Path.of(args[1]));
        System.out.println("PASS kit "+args[0]+" checks="+checks);
    }
}
