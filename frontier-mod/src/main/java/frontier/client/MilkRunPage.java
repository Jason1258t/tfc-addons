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

/** One server roster. A working barrel receives a batch, a vat receives full transport barrels. */
record MilkRunPage(UUID worker,UUID order,String phase,String status,List<Point> sources,List<Point> receivers) {
    record Point(BlockPos pos,int milk,int capacity,boolean vat) {}

    private static List<Point> endpoints(CompoundTag page,String key,boolean source) {
        if (!(page.get(key) instanceof ListTag rows) || !rows.isEmpty() && rows.getElementType()!=Tag.TAG_COMPOUND)
            return null;
        var seen=new HashSet<BlockPos>();
        var result=new ArrayList<Point>();
        for (var entry:rows) {
            var n=(CompoundTag)entry;
            if (!n.contains("Pos",Tag.TAG_LONG) || !n.contains("Milk",Tag.TAG_INT) || !n.contains("Capacity",Tag.TAG_INT)
                    || !source && (!n.contains("Vat",Tag.TAG_BYTE) || n.getByte("Vat")!=0 && n.getByte("Vat")!=1))
                return null;
            var p=new Point(BlockPos.of(n.getLong("Pos")),n.getInt("Milk"),n.getInt("Capacity"),source || n.getBoolean("Vat"));
            if (p.milk<0 || p.capacity<=0 || p.milk>p.capacity || !seen.add(p.pos)) return null;
            result.add(p);
        }
        return List.copyOf(result);
    }

    static MilkRunPage read(BlockPos core,UUID worker,UUID tracking,CompoundTag page) {
        if (!LandBook.Action.MILK_LIST.name().equals(page.getString("Action")) || !page.getBoolean("Success")
                || page.contains("Error") || page.contains("Signature") || !page.hasUUID("Worker")
                || !worker.equals(page.getUUID("Worker")) || LandBook.NONE.equals(worker)) return null;
        var phase=page.getString("Phase");
        var status=page.getString("Status");
        var order=page.hasUUID("Order")?page.getUUID("Order"):null;
        if (phase.isBlank() || tracking!=null && !tracking.equals(order)
                || (phase.equals("FREE")?page.contains("Order"):order==null || LandBook.NONE.equals(order) || status.isBlank()))
            return null;
        if (!phase.equals("FREE") && !phase.equals("DONE") && !phase.equals("CANCELLED"))
            return LandBook.milkRoute(0,core,page)==null?null:new MilkRunPage(worker,order,phase,status,List.of(),List.of());
        var sources=endpoints(page,"Sources",true);
        var receivers=endpoints(page,"Receivers",false);
        if (sources==null || receivers==null) return null;
        return new MilkRunPage(worker,order,phase,status,sources,receivers);
    }

    boolean active() {return !phase.equals("FREE") && !phase.equals("DONE") && !phase.equals("CANCELLED");}
    Request quote(int menu,BlockPos core,int source,int receiver,int amount,boolean cart) {
        if (active() || source<0 || source>=sources.size() || receiver<0 || receiver>=receivers.size()) return null;
        var from=sources.get(source);
        var to=receivers.get(receiver);
        if (from.milk<amount || to.capacity-to.milk<amount || to.vat!=(amount>=10000) || !to.vat && to.milk!=0)
            return null;
        return LandBook.milkQuote(menu,core,worker,from.pos,to.pos,amount,cart);
    }
}
