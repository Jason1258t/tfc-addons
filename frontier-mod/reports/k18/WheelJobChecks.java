package frontier;

import java.util.List;
import java.util.function.Consumer;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static frontier.CheeseChecks.*;

/** Journal only. Stand probes cover actual firmalife items, the TFC barrel and worker movement. */
final class WheelJobChecks {
    private static Item curd, wheel;
    private static final long CREATED=7056000;
    private static final BlockPos SECOND=new BlockPos(15,55,1);

    private static ItemStack batch(int count,long created) {
        var stack=new ItemStack(curd,count);
        var food=new CompoundTag();
        food.putLong("creation_date",created);
        stack.set(TradeChecks.food,food);
        return stack;
    }

    private static CompoundTag order(int n,String phase,int water) {
        var row=row(n,phase,2);
        var tag=new CompoundTag();
        tag.putUUID("Order",id(200+n));
        tag.putLong("Receiver",SECOND.asLong());
        tag.putInt("SaltWater",water);
        row.put("Wheel",tag);
        row.putLong("Created",CREATED);
        if (phase.equals("WHEEL_SEAL")) row.put("Cargo",batch(3,CREATED).save(lookup));
        if (phase.equals("WHEEL_DELIVER") || phase.equals("HELD")) row.put("Cargo",new ItemStack(wheel).save(lookup));
        return row;
    }

    private static void invalid(String phase,Consumer<CompoundTag> change) {
        var row=order(1,phase,750);
        change.accept(row);
        reject(row);
    }

    private static void roundTrips() {
        for (int water:List.of(750,1000)) {
            for (var phase:List.of("WHEEL_PICKUP","WHEEL_SEAL","WHEEL_WAIT","WHEEL_DELIVER","DONE","HELD")) {
                var old=row(2,"DONE",2);
                old.putLong("Created",CREATED);
                var image=file(order(1,phase,water),old);
                for (int round=0;round<3;round++) {
                    var jobs=CheeseJob.load(image.copy(),lookup);
                    check(!jobs.quarantined() && jobs.latest(id(2)).wheel()==null);
                    var current=jobs.latest(id(1));
                    check(current.phase().name().equals(phase) && current.id.equals(id(101)));
                    check(current.wheel().equals(new CheeseWheelBatch(id(201),current.plan.receiver(),SECOND,water,CREATED)));
                    var cargo=current.cargo();
                    if (phase.equals("WHEEL_SEAL")) check(ItemStack.matches(cargo,batch(3,CREATED)));
                    else if (phase.equals("WHEEL_DELIVER") || phase.equals("HELD")) check(ItemStack.matches(cargo,new ItemStack(wheel)));
                    else check(cargo.isEmpty());
                    cargo.shrink(1);
                    var saved=jobs.save(new CompoundTag(),lookup);
                    check(image.equals(saved));
                    image=saved;
                }
            }
        }
        // TFC may sanitize only the cargo during save. Preserve the signed original date as well.
        var image=file(order(1,"WHEEL_SEAL",750));
        FoodCapability.expiredBefore=CREATED+1;
        var jobs=CheeseJob.load(image.copy(),lookup);
        check(!jobs.quarantined() && jobs.latest(id(1)).wheel().created()==CREATED);
        var saved=jobs.save(new CompoundTag(),lookup);
        check(CourierFood.date(saved.getList("Batches",10).getCompound(0).get("Cargo"))==CourierFood.ROTTEN);
        check(!CheeseJob.load(saved.copy(),lookup).quarantined());
        FoodCapability.expiredBefore=0;
        reject(saved.getList("Batches",10).getCompound(0));
    }

    private static void duplicates() {
        var current=order(1,"WHEEL_WAIT",1000);
        reject(current,order(2,"WHEEL_SEAL",750));
        var legacy=row(2,"PICKUP",2);
        for (long pos:List.of(SECOND.asLong(),current.getLong("Barrel"))) {
            legacy.putLong("Barrel",pos);
            reject(current,legacy);
            reject(legacy,current);
        }
        check(!CheeseJob.load(file(order(1,"DONE",1000),legacy),lookup).quarantined());
        var duplicate=order(2,"DONE",750);
        duplicate.getCompound("Wheel").putUUID("Order",id(201));
        reject(current,duplicate);
        reject(current,row(2,"WHEEL_WAIT",2));
    }

    private static void corrupt() {
        for (var key:List.of("Wheel","Created","WithCloth","Cargo"))
            invalid("WHEEL_SEAL",r->r.remove(key));
        for (var key:List.of("Receiver","SaltWater","Order"))
            invalid("WHEEL_SEAL",r->r.getCompound("Wheel").remove(key));
        invalid("WHEEL_PICKUP",r->r.putBoolean("Spoiled",true));
        invalid("WHEEL_PICKUP",r->r.putInt("Count",1));
        invalid("WHEEL_PICKUP",r->r.putString("Phase","DELIVER"));
        invalid("WHEEL_PICKUP",r->r.getCompound("Wheel").putInt("SaltWater",751));
        invalid("WHEEL_PICKUP",r->r.getCompound("Wheel").putUUID("Order",id(101)));
        invalid("WHEEL_PICKUP",r->r.getCompound("Wheel").putUUID("Order",LandBook.NONE));
        for (var key:List.of("Work","Barrel"))
            invalid("WHEEL_PICKUP",r->r.getCompound("Wheel").putLong("Receiver",r.getLong(key)));
        invalid("WHEEL_PICKUP",r->r.getCompound("Wheel").putLong("Receiver",SECOND.east(100).asLong()));
        for (var phase:List.of("WHEEL_PICKUP","WHEEL_WAIT","DONE"))
            invalid(phase,r->r.put("Cargo",new ItemStack(wheel).save(lookup)));
        for (var cargo:List.of(batch(4,CREATED),batch(3,CREATED+1),new ItemStack(Items.STICK,3)))
            invalid("WHEEL_SEAL",r->r.put("Cargo",cargo.save(lookup)));
        invalid("WHEEL_DELIVER",r->r.remove("Cargo"));
        for (var cargo:List.of(new ItemStack(wheel,2),new ItemStack(Items.STICK)))
            invalid("WHEEL_DELIVER",r->r.put("Cargo",cargo.save(lookup)));
        for (var phase:List.of("WHEEL_SEAL","WHEEL_DELIVER")) {
            var cargo=phase.equals("WHEEL_SEAL")?batch(3,CREATED):new ItemStack(wheel);
            cargo.set(DataComponents.CUSTOM_NAME,Component.literal("other"));
            invalid(phase,r->r.put("Cargo",cargo.save(lookup)));
        }
    }

    public static void main(String[] args) {
        TradeChecks.bootstrap();
        var items=BuiltInRegistries.ITEM;
        ((MappedRegistry<?>)items).unfreeze();
        curd=Registry.register(items,ResourceLocation.parse("firmalife:food/milk_curd"),new Item(new Item.Properties()));
        wheel=Registry.register(items,ResourceLocation.parse("firmalife:gouda_wheel"),new Item(new Item.Properties()));
        items.freeze();
        lookup=TradeChecks.lookup;
        roundTrips();
        duplicates();
        corrupt();
        System.out.println("PASS gouda journal 750/1000 x 6 stages x 3 loads, legacy delivery, expiry, reserved barrels, duplicate orders, cargo checks");
    }
}
