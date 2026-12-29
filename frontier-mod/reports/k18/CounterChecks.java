package frontier;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** Real vanilla chest persistence. The item registry and TFC food component are local stand-ins. */
final class CounterChecks {
    static int checks;
    static final UUID VISIT=new UUID(18,1);
    static DataComponentType<CompoundTag> food;
    static Item gouda;
    static RegistryAccess lookup;
    static Function<ItemStack,Tag> image;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("case "+checks);
        checks++;
    }
    static void disputed(Runnable f) {
        try {f.run();}
        catch (IllegalStateException expected) {checks++;return;}
        throw new AssertionError("not held "+checks);
    }
    static ItemStack slice(long date,String age) {
        var stack=new ItemStack(gouda);
        var data=new CompoundTag();
        data.putLong("creation_date",date);
        var traits=new ListTag();
        traits.add(StringTag.valueOf("firmalife:"+age));
        data.put("traits",traits);
        stack.set(food,data);
        return stack;
    }
    static void setup() {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var items=BuiltInRegistries.ITEM;
        var components=BuiltInRegistries.DATA_COMPONENT_TYPE;
        ((MappedRegistry<?>)items).unfreeze();
        ((MappedRegistry<?>)components).unfreeze();
        gouda=Registry.register(items,ResourceLocation.parse("firmalife:food/gouda"),new Item(new Item.Properties()));
        food=Registry.register(components,ResourceLocation.parse("tfc:food"),
                DataComponentType.<CompoundTag>builder().persistent(CompoundTag.CODEC).build());
        components.freeze();
        items.freeze();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        image=stack->stack.save(lookup);
    }

    static void persistence() {
        var state=Blocks.CHEST.defaultBlockState();
        var chest=new ChestBlockEntity(BlockPos.ZERO,state);
        var data=chest.getPersistentData();
        var till=new ItemStack(Items.GOLD_NUGGET,16);
        chest.setItem(0,till);
        var old=slice(7000000,"aged");
        chest.setItem(1,old);
        var tray=new CompoundTag();
        var plates=new ListTag();
        var plate=new CompoundTag();
        plate.putInt("Slot",2);
        plates.add(plate);
        tray.put("Plates",plates);
        data.put(RestaurantCounter.KEY,tray);
        var signed=tray.copy();
        var cargo=slice(7056000,"aged");
        var expected=image.apply(cargo);
        check(!CheeseCounter.put(chest,data,old,VISIT,0,image));
        check(!CheeseCounter.put(chest,data,cargo,LandBook.NONE,0,image));
        check(!CheeseCounter.put(chest,data,cargo.copyWithCount(2),VISIT,0,image));
        check(!data.contains(CheeseCounter.KEY));
        tray.putBoolean("Pending",true);
        check(!CheeseCounter.put(chest,data,cargo,VISIT,0,image));
        tray.remove("Pending");
        check(CheeseCounter.put(chest,data,cargo,VISIT,0,image));
        check(cargo.isEmpty() && expected.equals(image.apply(chest.getItem(3))));
        check(chest.getItem(0)==till && till.getCount()==16 && chest.getItem(1)==old && old.getCount()==1);
        check(chest.getItem(2).isEmpty() && signed.equals(data.get(RestaurantCounter.KEY)));
        check(CourierFood.date(image.apply(old))==7000000);
        var fresh=slice(7056000,"vintage");
        var second=new UUID(18,2);
        check(CheeseCounter.put(chest,data,fresh,second,0,image) && fresh.isEmpty());
        check(CheeseSlice.quality((CompoundTag)image.apply(chest.getItem(4)),"vintage",7056000));
        check(chest.removeItemNoUpdate(3).getCount()==1);
        var reloaded=(ChestBlockEntity)BlockEntity.loadStatic(BlockPos.ZERO,state,chest.saveWithFullMetadata(lookup),lookup);
        check(reloaded!=null && reloaded.getItem(3).isEmpty() && reloaded.getItem(4).getCount()==1);
        var stock=slice(7057000,"aged");
        disputed(()->CheeseCounter.put(reloaded,reloaded.getPersistentData(),stock,VISIT,0,image));
        disputed(()->CheeseCounter.put(reloaded,reloaded.getPersistentData(),stock,second,0,image));
        check(stock.getCount()==1 && reloaded.getItem(3).isEmpty());
        check(CheeseCounter.put(reloaded,reloaded.getPersistentData(),stock,new UUID(18,3),0,image));
        check(stock.isEmpty() && CourierFood.date(image.apply(reloaded.getItem(3)))==7057000);
    }

    static void spaces() {
        for (int target=1;target<=16;target++) for (int a=0;a<=32;a++) for (int b=0;b<=16;b++) {
            var stock=new KitchenStockTarget.Stock(a,b,1);
            int next=stock.batches()+1;
            int missing=stock.batches()>=target?0:(stock.missing("tfc:food/carrot",next)>0?1:0)
                    +(stock.missing("tfc:food/cabbage",next)>0?1:0);
            check(CheeseCounter.keep(stock,target)==missing);
        }
        var box=new SimpleContainer(27);
        for (int n=0;n<27;n++) box.setItem(n,new ItemStack(Items.BOWL));
        var cargo=slice(7056000,"aged");
        var data=new CompoundTag();
        check(!CheeseCounter.put(box,data,cargo,VISIT,0,image));
        box.removeItemNoUpdate(26);
        check(!CheeseCounter.put(box,data,cargo,VISIT,1,image));
        check(cargo.getCount()==1 && data.isEmpty());
        check(CheeseCounter.put(box,data,cargo,VISIT,0,image) && cargo.isEmpty());
        check(box.getItem(26).getCount()==1 && box.countItem(Items.BOWL)==26);
    }

    static void callbacks() {
        for (boolean after:List.of(false,true)) {
            var data=new CompoundTag();
            var cargo=slice(7056000,"aged");
            var box=new SimpleContainer(27) {
                @Override public void setItem(int i,ItemStack s) {
                    if (after) super.setItem(i,s);
                    throw new IllegalStateException("callback");
                }
            };
            disputed(()->CheeseCounter.put(box,data,cargo,VISIT,0,image));
            check(cargo.isEmpty()==after && cargo.getCount()+box.countItem(gouda)==1);
            disputed(()->CheeseCounter.put(box,data,slice(7056000,"aged"),VISIT,0,image));
            check(cargo.getCount()+box.countItem(gouda)==1);
        }
        var data=new CompoundTag();
        data.putInt(CheeseCounter.KEY,123);
        var cargo=slice(7056000,"aged");
        var box=new SimpleContainer(27);
        disputed(()->CheeseCounter.put(box,data,cargo,VISIT,0,image));
        check(box.isEmpty() && cargo.getCount()==1);
    }

    public static void main(String[] args) {
        setup();
        persistence();
        spaces();
        callbacks();
        System.out.printf("PASS cheese-counter checks=%d visits=3 reload=verified cash=untouched held=2%n",checks);
    }
}
