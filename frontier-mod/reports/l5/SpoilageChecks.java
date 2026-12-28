package frontier;

import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import static frontier.CourierChecks.*;
import static frontier.CourierJob.Phase.*;

/** Detached NBT comparison and actual vanilla item component codecs. Real TFC expiry belongs on the stand. */
public final class SpoilageChecks {
    private static CompoundTag image(long date) {
        var n=new CompoundTag();
        var components=new CompoundTag();
        var food=new CompoundTag();
        food.putLong("creation_date",date);
        components.put("tfc:food",food);
        n.put("components",components);
        n.putString("id","tfc:food/cabbage");
        n.putInt("count",1);
        return n;
    }

    private static void transition() {
        var bill=image(7056000);
        check(CourierFood.sameAfterDecay(bill,image(-4)) && bill.equals(image(7056000)),"date on receipt");
        for (long date:new long[]{-1,-2,-3,0,7056001}) {
            check(!CourierFood.sameAfterDecay(bill,image(date)),"unexpected date "+date);
        }
        check(!CourierFood.sameAfterDecay(image(-4),bill),"rejuvenation");
        for (var field:List.of("id","count","traits","tag","type","missing")) {
            var changed=image(-4);
            var components=changed.getCompound("components");
            var food=components.getCompound("tfc:food");
            switch (field) {
                case "id" -> changed.putString("id","tfc:food/carrot");
                case "count" -> changed.putInt("count",2);
                case "traits" -> food.putString("traits","changed");
                case "tag" -> components.putString("minecraft:custom_name","changed");
                case "type" -> food.putInt("creation_date",-4);
                case "missing" -> components.remove("tfc:food");
            }
            check(!CourierFood.sameAfterDecay(bill,changed),"accepted "+field);
        }
        System.out.println("PASS L5 comparison limited to original nonnegative date -> -4, unchanged receipt, six tamper cases");
    }

    private static void seals() {
        for (int kind=0;kind<3;kind++) {
            var stack=goods(1);
            if (kind!=0) {
                var old=new CompoundTag();
                if (kind==2) old.putString("Other","keep");
                stack.set(DataComponents.CUSTOM_DATA,CustomData.of(old));
            }
            var original=stack.save(lookup);
            check(!CourierFood.unseal(stack,ORDER,71,original),"missing seal");
            CourierFood.seal(stack,ORDER,71);
            var sealed=stack.save(lookup);
            denied(()->CourierFood.seal(stack,ORDER,71));
            var roundtrip=ItemStack.parse(lookup,sealed).orElseThrow();
            check(!CourierFood.unseal(roundtrip,OTHER,71,original)
                    && !CourierFood.unseal(roundtrip,ORDER,72,original)
                    && sealed.equals(roundtrip.save(lookup)),"wrong seal altered cargo");
            check(CourierFood.unseal(roundtrip,ORDER,71,original)
                    && original.equals(roundtrip.save(lookup)),"metadata after unseal "+kind);
            check(CourierFood.inspect(roundtrip,71)==CourierFood.State.UNKNOWN,"missing TFC component");
        }
        System.out.println("PASS L5 missing, repeated and wrong seals rejected, absent, empty and unrelated custom data round-trip");
    }

    private static void shipping() {
        var trip=new FreightChecks.Trip();
        trip.reserve();
        var original=trip.source.items().getItem(0);
        CourierFood.seal(original,OTHER,21);
        trip.move();
        check(trip.o().phase()==RESERVED && trip.cart.isEmpty(),"sealed goods reloaded");
        trip.source.items().setItem(0,goods(6));
        trip.move();
        var saved=trip.image();
        trip.reload(saved.copy());
        check(trip.o().phase()==CARRYING,"legacy cart");
        for (var key:List.of("PackedDate","ReturnedRotten")) {
            var root=saved.getCompound("Book").copy();
            var row=root.getList("Orders",10).getCompound(0);
            if (key.equals("PackedDate")) row.putLong(key,7);
            else row.putBoolean(key,true);
            var evidence=root.copy();
            check(CourierJob.load(root,lookup).quarantined() && root.equals(evidence),"forged receipt "+key);
        }
        trip.move();
        trip.counts(2,0,4);
        check(trip.o().phase()==DONE,"legacy delivery");
        System.out.println("PASS L5 reject sealed pickup and two invalid receipts, unchanged input, ordinary legacy shipment delivered");
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        transition();
        seals();
        shipping();
    }
}
