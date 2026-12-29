package frontier;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import static frontier.CheeseChecks.*;

/** Disk contract. The registry fixture only exercises item identity and preservation. */
final class CellarJournalChecks {
    static Item head;
    static int rejected;
    static CompoundTag delivery(int n,String phase) {
        var t=row(n,phase,2);
        t.remove("WithCloth");
        t.remove("Count");
        t.remove("Barrel");
        t.putUUID("WheelOrder",id(200+n));
        t.putLong("Floor",new BlockPos(15,54,n).asLong());
        if (phase.equals("PLACE")) t.put("Cargo",new ItemStack(head).save(lookup));
        return t;
    }
    static void refuse(CompoundTag... rows) {
        var snapshot=file(rows);
        var b=CellarJob.load(snapshot.copy(),lookup);
        check(b.quarantined() && !b.isDirty() && b.save(new CompoundTag(),lookup).equals(snapshot));
        rejected++;
    }
    static void conflict(Consumer<CompoundTag> change) {
        var other=delivery(2,"PLACE");
        change.accept(other);
        refuse(delivery(1,"RIPEN"),other);
    }
    public static void main(String[] args) {
        TradeChecks.bootstrap();
        var items=BuiltInRegistries.ITEM;
        ((MappedRegistry<?>)items).unfreeze();
        head=Registry.register(items,ResourceLocation.parse("firmalife:gouda_wheel"),new Item(new Item.Properties()));
        items.freeze();
        lookup=TradeChecks.lookup;
        for (String phase:List.of("PICKUP","PLACE","RIPEN","HELD","HELD_WITH_ITEM")) {
            var t=delivery(1,phase.equals("HELD_WITH_ITEM")?"PLACE":phase);
            if (phase.equals("HELD_WITH_ITEM")) t.putString("Phase","HELD");
            var snapshot=file(t,delivery(2,"RIPEN"));
            for (int i=0;i<3;i++) {
                var job=CellarJob.load(snapshot.copy(),lookup);
                check(!job.quarantined() && job.save(new CompoundTag(),lookup).equals(snapshot));
                snapshot=job.save(new CompoundTag(),lookup);
            }
            for (String key:t.getAllKeys()) {
                if (phase.equals("HELD_WITH_ITEM") && key.equals("Cargo")) continue;
                var copy=t.copy();
                copy.remove(key);
                refuse(copy);
            }
            for (String key:List.of("Town","Owner","Worker","Vacancy","WheelOrder","Order")) {
                var copy=t.copy();
                copy.putUUID(key,LandBook.NONE);
                refuse(copy);
            }
            for (var item:List.of(new ItemStack(head,2),new ItemStack(Items.STICK),new ItemStack(head))) {
                if (item.is(head) && item.getCount()==1 && (phase.equals("PLACE") || phase.startsWith("HELD"))) continue;
                var copy=t.copy();
                copy.put("Cargo",item.save(lookup));
                refuse(copy);
            }
        }
        var a=delivery(1,"PICKUP");
        for (var key:List.of("Worker","Order","WheelOrder","Work","Floor"))
            conflict(b->b.put(key,a.get(key).copy()));
        conflict(b->b.putUUID("Order",a.getUUID("WheelOrder")));
        conflict(b->b.putLong("Floor",BlockPos.of(a.getLong("Floor")).above().asLong()));
        conflict(b->b.putLong("Floor",BlockPos.of(a.getLong("Work")).below().asLong()));
        conflict(b->b.putLong("Floor",BlockPos.of(a.getLong("Core")).north(64).asLong()));
        System.out.println("PASS cellar journal 5 states x 3 loads, invalid snapshots="+rejected);
    }
}
