package frontier.client;

import frontier.LandBook;
import frontier.LandBook.Request;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;

/** Keep the barrel and worker from one list. The stock and both recipe stages are priced by the server. */
public record CheesePage(UUID worker,BlockPos work,UUID order,String status,boolean active,List<Barrel> barrels) {
    public record Barrel(BlockPos pos,int count,String reason,UUID curdOrder,int water,long first) {
        public boolean wheel() {return count==3;}
        public boolean ready() {
            return reason.isBlank() && (count==1 || count==2 || wheel() && curdOrder!=null
                    && !LandBook.NONE.equals(curdOrder) && (water==750 || water==1000) && first!=pos.asLong());
        }
    }
    public static Request list(int menu,BlockPos core,BlockPos work) {
        return new Request(menu,CHEESE_LIST,core,work,work,LandBook.NONE,0,0);
    }
    private static boolean success(CompoundTag page,LandBook.Action action,BlockPos work) {
        return action.name().equals(page.getString("Action")) && page.getBoolean("Success") && !page.contains("Error") && !page.contains("Cellar") && !page.contains("Service")
                && page.hasUUID("Worker") && !page.getUUID("Worker").equals(LandBook.NONE)
                && page.contains("Work",Tag.TAG_LONG) && page.getLong("Work")==work.asLong();
    }
    public static CheesePage read(BlockPos work,CompoundTag page) {
        if (!success(page,CHEESE_LIST,work) || page.contains("Signature")) return null;
        var worker=page.getUUID("Worker");
        var phase=page.getString("Phase");
        var status=page.getString("Status");
        var order=page.hasUUID("Order")?page.getUUID("Order"):null;
        if (phase.isEmpty()) {
            if (page.contains("Order")) return null;
        } else if (order==null || order.equals(LandBook.NONE) || status.isBlank()) return null;
        boolean list=page.contains("Barrels",Tag.TAG_LIST);
        if (list!=(phase.isEmpty() || phase.equals("DONE"))) return null;
        var seen=new HashSet<BlockPos>();
        var rows=new ArrayList<Barrel>();
        for (var entry:page.getList("Barrels",Tag.TAG_COMPOUND)) {
            var n=(CompoundTag)entry;
            if (!n.contains("Pos",Tag.TAG_LONG) || !n.contains("Count",Tag.TAG_INT)
                    || !n.contains("Reason",Tag.TAG_STRING)) return null;
            var row=new Barrel(BlockPos.of(n.getLong("Pos")),n.getInt("Count"),n.getString("Reason"),
                    n.hasUUID("CurdOrder")?n.getUUID("CurdOrder"):null,n.getInt("SaltWater"),n.getLong("FirstBarrel"));
            if (row.wheel() && row.ready() && (!n.contains("FirstBarrel",Tag.TAG_LONG) || !row.curdOrder.equals(order))) return null;
            if (row.pos.equals(work) || !seen.add(row.pos) || row.reason.isBlank() && !row.ready()) return null;
            rows.add(row);
        }
        // An empty list means no barrels. An absent list means the current job still owns its barrel.
        return new CheesePage(worker,work,order,status,!list,List.copyOf(rows));
    }
    public Selection select(int menu,BlockPos core,int index) {
        if (active() || index<0 || index>=barrels.size()) return null;
        var row=barrels.get(index);
        if (!row.ready()) return null;
        return new Selection(new Request(menu,CHEESE_QUOTE,core,work,row.pos,worker,0,row.wheel()?1:0),row.count,row.curdOrder,row.water,row.first);
    }

    public record Selection(Request quote,int count,UUID curdOrder,int water,long first) {
        private boolean matches(CompoundTag page,LandBook.Action action) {
            return (quote.choice()==1?curdOrder!=null && page.hasUUID("CurdOrder") && curdOrder.equals(page.getUUID("CurdOrder"))
                    && page.getInt("SaltWater")==water && page.contains("FirstBarrel",Tag.TAG_LONG)
                    && page.getLong("FirstBarrel")==first:!page.contains("CurdOrder") && !page.contains("SaltWater"))
                    && success(page,action,quote.first()) && quote.id().equals(page.getUUID("Worker"))
                    && page.contains("Receiver",Tag.TAG_LONG) && quote.last().asLong()==page.getLong("Receiver")
                    && page.contains("Count",Tag.TAG_INT) && count==page.getInt("Count");
        }
        public Request approval(CompoundTag page) {
            if (!matches(page,CHEESE_QUOTE) || page.contains("Order") || page.getString("Estimate").isBlank()
                    || !page.contains("Signature",Tag.TAG_LONG) || page.getLong("Signature")==0) return null;
            return new Request(quote.menu(),CHEESE_ASSIGN,quote.center(),quote.first(),quote.last(),quote.id(),
                    page.getLong("Signature"),quote.choice());
        }
        public boolean accepted(CompoundTag page) {
            return matches(page,CHEESE_ASSIGN) && page.hasUUID("Order") && !page.getUUID("Order").equals(LandBook.NONE)
                    && !page.contains("Signature") && !page.getString("Status").isBlank();
        }
    }
}
