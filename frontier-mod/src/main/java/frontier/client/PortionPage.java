package frontier.client;

import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;

/** A counter's coordinates identify the delivery route. Its seal identifies the actual kitchen. */
record PortionPage(UUID worker,BlockPos work,int goal,int stock,int kitchen,int personal,int remaining,
                   String status,Counter destination,List<Counter> counters) {
    enum Kind {
        KITCHEN(30), PERSONAL(20), STOCK(10);
        final int base;
        Kind(int base) {this.base=base;}
    }
    record Counter(BlockPos store,UUID seal) {
        static Counter read(CompoundTag row) {
            if (!row.contains("Store",Tag.TAG_LONG) || !row.hasUUID("Seal")
                    || LandBook.NONE.equals(row.getUUID("Seal"))) return null;
            return new Counter(BlockPos.of(row.getLong("Store")),row.getUUID("Seal"));
        }
    }

    static Request list(int menu,BlockPos core,BlockPos work) {
        return new Request(menu,CHEESE_LIST,core,work,work,LandBook.NONE,0,3);
    }

    private static PortionPage snapshot(UUID worker,BlockPos work,LandBook.Action action,CompoundTag p) {
        if (!action.name().equals(p.getString("Action")) || !p.getBoolean("Success") || p.contains("Error")
                || !p.contains("Service",Tag.TAG_BYTE) || p.getByte("Service")!=1
                || p.contains("Cellar") || p.contains("Barrels")
                || !p.hasUUID("Worker") || !worker.equals(p.getUUID("Worker")) || LandBook.NONE.equals(worker)
                || !p.contains("Work",Tag.TAG_LONG) || p.getLong("Work")!=work.asLong()
                || p.getString("Status").isBlank() || !(p.get("Counters") instanceof ListTag rows)
                || !rows.isEmpty() && rows.getElementType()!=Tag.TAG_COMPOUND) return null;
        for (String key:new String[]{"Goal","Stock","Kitchen","Personal","Remaining"})
            if (!p.contains(key,Tag.TAG_INT) || p.getInt(key)<0 || p.getInt(key)>4) return null;
        var stores=new HashSet<BlockPos>();
        var counters=new ArrayList<Counter>();
        for (var entry:rows) {
            var row=Counter.read((CompoundTag)entry);
            if (row==null || !stores.add(row.store)) return null;
            counters.add(row);
        }
        // A missing counter cannot receive a new order. The old destination can still be cancelled.
        Counter destination=null;
        if (p.getInt("Kitchen")>0) {
            destination=Counter.read(p);
            if (destination==null) return null;
        } else if (p.contains("Store") || p.contains("Seal")) return null;
        return new PortionPage(worker,work,p.getInt("Goal"),p.getInt("Stock"),p.getInt("Kitchen"),
                p.getInt("Personal"),p.getInt("Remaining"),p.getString("Status"),destination,List.copyOf(counters));
    }

    static PortionPage read(UUID worker,BlockPos work,CompoundTag p) {
        if (p.contains("Signature") || p.contains("Confirmed") || p.contains("Choice") || p.contains("Destination"))
            return null;
        return snapshot(worker,work,CHEESE_LIST,p);
    }

    int pending(Kind kind) {
        return switch (kind) {case KITCHEN -> kitchen;case PERSONAL -> personal;case STOCK -> 0;};
    }

    Selection select(int menu,BlockPos core,Kind kind,int amount,Counter counter) {
        if (amount<0 || amount>4) return null;
        if (kind==Kind.STOCK) {
            if (amount==goal) return null;
        } else if ((pending(kind)>0)!=(amount==0)) return null;
        if (kind==Kind.KITCHEN) {
            if (counter==null || !(amount==0?counter.equals(destination):counters.contains(counter))) return null;
        } else if (counter!=null) return null;
        var request=new Request(menu,CHEESE_QUOTE,core,work,counter==null?work:counter.store,worker,0,kind.base+amount);
        return new Selection(this,request,kind,amount,counter);
    }

    private static PortionPage response(Request q,CompoundTag p) {
        if (!p.contains("Choice",Tag.TAG_INT) || p.getInt("Choice")!=q.choice()
                || !p.contains("Destination",Tag.TAG_LONG) || p.getLong("Destination")!=q.last().asLong()) return null;
        return snapshot(q.id(),q.first(),q.action(),p);
    }

    record Selection(PortionPage before,Request quote,Kind kind,int amount,Counter counter) {
        Offer review(CompoundTag p) {
            var now=response(quote,p);
            if (now==null || now.goal!=before.goal || now.stock!=before.stock || now.kitchen!=before.kitchen
                    || now.personal!=before.personal || now.remaining!=before.remaining || !now.status.equals(before.status)
                    || !java.util.Objects.equals(now.destination,before.destination)
                    || kind==Kind.KITCHEN && amount>0 && !now.counters.contains(counter)
                    || !p.contains("Signature",Tag.TAG_LONG) || p.getLong("Signature")==0
                    || p.contains("Confirmed") || p.getString("Estimate").isBlank()) return null;
            var confirm=new Request(quote.menu(),CHEESE_ASSIGN,quote.center(),quote.first(),quote.last(),quote.id(),
                    p.getLong("Signature"),quote.choice());
            return new Offer(this,confirm,p.getString("Estimate"));
        }
    }

    record Offer(Selection selection,Request confirm,String estimate) {
        PortionPage receipt(CompoundTag p) {
            if (p.contains("Signature") || !p.contains("Confirmed",Tag.TAG_LONG)
                    || p.getLong("Confirmed")!=confirm.revision()) return null;
            var now=response(confirm,p);
            var prior=selection.before;
            int amount=selection.amount;
            boolean setKitchen=selection.kind==Kind.KITCHEN;
            if (now==null || now.goal!=(selection.kind==Kind.STOCK?amount:prior.goal)
                    || now.personal!=(selection.kind==Kind.PERSONAL?amount:prior.personal)
                    || now.kitchen!=(setKitchen?amount:prior.kitchen)
                    || !java.util.Objects.equals(now.destination,setKitchen?(amount==0?null:selection.counter):prior.destination))
                return null;
            return now;
        }
    }
}
