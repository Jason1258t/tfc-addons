package frontier;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;

import static frontier.KitchenTfc.is;
import static frontier.PizzaCargo.Slot.*;
import static frontier.Territory.require;

/** Items carried by one hired cook. A stock entry is only a comparison against a physical slot. */
final class PizzaCargo {
    enum Slot { DOUGH, BASIL, SALT, OIL, TOMATO, GARLIC, SEASONING, WATER, BASE, SAUCE, SLICE, GRATED, KNIFE, PEEL, LOG, DISH }
    static final String STOCK="FrontierPizzaStock";
    private static final String FOOD="firmalife:food/";
    final EnumMap<Slot,ItemStack> items=new EnumMap<>(Slot.class);
    final List<ItemStack> extras=new ArrayList<>();
    CompoundTag source=new CompoundTag();

    ItemStack get(Slot s) { return items.getOrDefault(s,ItemStack.EMPTY); }
    boolean has(Slot s) { return !get(s).isEmpty(); }
    void put(Slot s,ItemStack item) {
        require(!has(s) && !item.isEmpty(),"Проверьте груз повара");
        items.put(s,item);
    }

    private static ItemStack take(FarmInventory box,int n,Predicate<ItemStack> match,String missing) {
        for (int i=0;i<n;i++) {
            var stack=box.get(i);
            if (stack.isEmpty() || CourierFood.sealed(stack)) continue;
            if (match.test(stack.copyWithCount(1))) return box.takeGoods(i,1);
        }
        throw new IllegalArgumentException("Для пиццы нужен "+missing);
    }

    private static boolean bucket(ItemStack item,boolean oil,int need) {
        if (!is(item,"tfc:wooden_bucket")) return false;
        var cap=item.getCapability(Capabilities.FluidHandler.ITEM);
        if (cap==null || cap.getTanks()!=1) return false;
        var f=cap.getFluidInTank(0);
        return f.getAmount()>=need && f.isComponentsPatchEmpty() && (oil
                ?f.is(TagKey.create(Registries.FLUID,ResourceLocation.parse("firmalife:oils")))
                :f.is(net.minecraft.world.level.material.Fluids.WATER));
    }

    static ItemStack log(FarmInventory box,int n) {
        return take(box,n,KitchenTfc::oneLog,"дубовый чурбак");
    }

    // Only the last verified kitchen output can replace a new preparation. No regenerated stock.
    private void leftovers(ServerLevel l,ChestBlockEntity chest,FarmInventory box) {
        var data=chest.getPersistentData();
        if (!data.contains(STOCK)) return;
        for (var entry:SettlementData.rows(data,STOCK,6)) {
            var row=(CompoundTag)entry;
            int slot=row.getInt("Slot");
            require(row.contains("Slot",3) && slot>=0 && slot<chest.getContainerSize(),"Сверьте остатки на кухне");
            var item=box.get(slot);
            if (item.isEmpty() || !item.save(l.registryAccess()).equals(row.get("Image"))
                    || CourierFood.sealed(item) || !KitchenPizza.usable(l,KitchenReadiness.detached(l,item))) continue;
            if (is(item,KitchenPizza.GRATED)) {
                var proof=row.getCompound("Source");
                require(item.getCount()<=3 && "firmalife:food/gouda".equals(proof.getString("id"))
                        && CheeseSlice.quality(proof,null,Long.MAX_VALUE),"Сверьте происхождение гауды");
                source=proof.copy();
                put(GRATED,box.takeGoods(slot,item.getCount()));
            } else {
                var key=is(item,FOOD+"pizza_dough") ? BASE : SAUCE;
                require(item.getCount()==1 && (key==BASE || is(item,FOOD+"tomato_sauce")),"Сверьте остатки соуса");
                if (!has(key)) put(key,box.takeGoods(slot,1));
                else extras.add(box.takeGoods(slot,1));
            }
        }
    }

    static PizzaCargo plan(ServerLevel l,ChestBlockEntity chest,FarmInventory box,int oil,int water) {
        int n=chest.getContainerSize();
        var c=new PizzaCargo();
        c.leftovers(l,chest,box);
        if (!c.has(BASE)) {
            c.put(DOUGH,take(box,n,x->x.is(TagKey.create(Registries.ITEM,ResourceLocation.parse("c:foods/dough")))
                    && KitchenTfc.fresh(KitchenReadiness.detached(l,x)),"кусок свежего теста"));
            c.put(BASIL,take(box,n,x->is(x,"firmalife:spice/basil_leaves"),"базилик"));
            c.put(SALT,take(box,n,x->is(x,"tfc:powder/salt"),"запас соли для основы"));
            if (oil>0) c.put(OIL,take(box,n,x->bucket(x,true,oil),"запас масла в деревянном ведре"));
        }
        if (!c.has(SAUCE)) {
            c.put(TOMATO,take(box,n,x->is(x,"tfc:food/tomato") && KitchenTfc.fresh(KitchenReadiness.detached(l,x)),"свежий томат"));
            c.put(GARLIC,take(box,n,x->is(x,"tfc:food/garlic") && KitchenTfc.fresh(KitchenReadiness.detached(l,x)),"свежий чеснок"));
            c.put(SEASONING,take(box,n,x->is(x,"tfc:powder/salt"),"запас соли для соуса"));
            if (water>0) c.put(WATER,take(box,n,x->bucket(x,false,water),"запас воды в деревянном ведре"));
        }
        if (!c.has(GRATED)) {
            c.put(SLICE,take(box,n,x->CheeseSlice.portion(l,x),"ломтик выдержанной гауды"));
            c.put(KNIFE,take(box,n,x->CheeseSlice.knife(x) && x.isDamageableItem()
                    && x.getDamageValue()+1<x.getMaxDamage(),"исправный нож"));
        }
        c.put(PEEL,take(box,n,x->is(x,"firmalife:peel"),"инструмент для снятия пиццы"));
        c.put(LOG,log(box,n));
        int empty=0;
        for (int i=0;i<n;i++) if (box.get(i).isEmpty()) empty++;
        int back=3+c.extras.size()+(c.has(BASE)?0:3)+(c.has(SAUCE)?0:2)
                +(c.has(OIL)?1:0)+(c.has(WATER)?1:0)+(c.has(KNIFE)?1:0)+(c.get(GRATED).getCount()==1?0:1);
        require(empty>=back,"Освободите ещё "+(back-empty)+" мест для блюда, тары и остатков");
        return c;
    }

    List<ItemStack> ingredients(boolean base) {
        return base?List.of(get(DOUGH),get(SALT),get(BASIL)):List.of(get(TOMATO),get(SEASONING),get(GARLIC));
    }

    void prepared(boolean base,List<ItemStack> products) {
        put(base?BASE:SAUCE,products.getFirst());
        extras.addAll(products.subList(1,products.size()));
    }

    KitchenPizza.Batch assemble(ServerLevel level) throws ReflectiveOperationException {
        return has(GRATED)?KitchenPizza.reuse(level,get(BASE),get(SAUCE),get(GRATED),source)
                :KitchenPizza.assemble(level,get(BASE),get(SAUCE),get(SLICE),get(KNIFE));
    }

    void loaded(KitchenPizza.Batch batch) {
        for (var key:List.of(BASE,SAUCE,SLICE,KNIFE,GRATED)) items.remove(key);
        if (!batch.knife().isEmpty()) put(KNIFE,batch.knife());
        if (!batch.leftover().isEmpty()) put(GRATED,batch.leftover());
        source=batch.source().copy();
    }

    private static int deposit(FarmInventory box,int n,ItemStack stack) {
        for (int i=0;i<n;i++) if (box.get(i).isEmpty()) {
            box.put(stack.copy(),i,i+1);
            return i;
        }
        throw new IllegalArgumentException("Освободите место для возврата посуды и остатков");
    }

    record Delivery(int slot,ListTag stock,boolean packed) {}
    Delivery deliver(FarmInventory box,int n,ServerLevel level) {
        var lookup=level.registryAccess();
        var left=new ArrayList<>(extras);
        if (has(GRATED)) left.add(get(GRATED));
        var stock=new ListTag();
        for (var item:left) {
            var row=new CompoundTag();
            row.putInt("Slot",deposit(box,n,item));
            row.put("Image",item.save(lookup));
            if (item==get(GRATED)) row.put("Source",source.copy());
            stock.add(row);
        }
        for (var key:List.of(KNIFE,PEEL,OIL,WATER,LOG)) if (has(key)) deposit(box,n,get(key));
        int packed=PizzaKeeping.vessel(box,n,get(DISH),level);
        return new Delivery(packed>=0?packed:deposit(box,n,get(DISH)),stock,packed>=0);
    }

    CompoundTag write(HolderLookup.Provider lookup) {
        var tag=new CompoundTag();
        items.forEach((s,x)->{if (!x.isEmpty()) tag.put(s.name(),x.save(lookup));});
        var left=new ListTag();
        for (var x:extras) left.add(x.save(lookup));
        tag.put("Extras",left);
        tag.put("Source",source.copy());
        return tag;
    }

    static PizzaCargo read(HolderLookup.Provider lookup,CompoundTag tag) {
        var c=new PizzaCargo();
        for (var s:Slot.values()) if (tag.contains(s.name())) {
            var x=FarmInventory.parse(tag,s.name(),lookup);
            require(x.getCount()==1 || s==GRATED && x.getCount()<=3,"Проверьте размер груза");
            c.put(s,x);
        }
        for (var n:SettlementData.rows(tag,"Extras",5)) {
            var x=ItemStack.parse(lookup,n).orElseThrow();
            require(x.getCount()==1 && (is(x,FOOD+"pizza_dough") || is(x,FOOD+"tomato_sauce")),"Остатки");
            c.extras.add(x);
        }
        c.source=tag.getCompound("Source").copy();
        require(tag.equals(c.write(lookup)),"Повреждён груз повара");
        return c;
    }
}
