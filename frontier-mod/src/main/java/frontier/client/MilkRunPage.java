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
    record Parking(UUID id,int count,BlockPos destination) {
        boolean matches(Point to,int amount) {
            return destination.equals(to.pos) && count==Math.max(1,amount/10000);
        }
    }
    record Point(BlockPos pos,int milk,int capacity,boolean vat,Parking parking) {}
    record Repeat(int receiver,int amount) {}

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
            var pos=BlockPos.of(n.getLong("Pos"));
            Parking parking=null;
            if (source) {
                if (n.contains("Parked") && !n.contains("Parked",Tag.TAG_INT)) return null;
                int count=n.getInt("Parked");
                if (count==0) {
                    if (n.contains("Parking") || n.contains("Destination")) return null;
                } else {
                    if (count<1 || count>3 || !n.hasUUID("Parking") || LandBook.NONE.equals(n.getUUID("Parking"))
                            || !n.contains("Destination",Tag.TAG_LONG) || n.getLong("Destination")==pos.asLong()) return null;
                    parking=new Parking(n.getUUID("Parking"),count,BlockPos.of(n.getLong("Destination")));
                }
            }
            var p=new Point(pos,n.getInt("Milk"),n.getInt("Capacity"),source || n.getBoolean("Vat"),parking);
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
        var ids=new HashSet<UUID>();
        for (var p:sources) if (p.parking!=null && (p.parking.destination.equals(core) || !ids.add(p.parking.id))) return null;
        return new MilkRunPage(worker,order,phase,status,sources,receivers);
    }

    boolean active() {return !phase.equals("FREE") && !phase.equals("DONE") && !phase.equals("CANCELLED");}
    Parking parking(int source) {
        return source>=0 && source<sources.size()?sources.get(source).parking:null;
    }

    // Only the amount and destination are preselected. Availability and the signed review still apply.
    Repeat repeat(int source,int amount) {
        var parked=parking(source);
        if (parked==null) return null;
        for (int i=0;i<receivers.size();i++) {
            var to=receivers.get(i);
            int next=to.vat?parked.count*10000:amount==4000?4000:2000;
            if (parked.matches(to,next)) return new Repeat(i,next);
        }
        return null;
    }

    Request quote(int menu,BlockPos core,int source,int receiver,int amount,boolean cart) {
        if (active() || source<0 || source>=sources.size() || receiver<0 || receiver>=receivers.size()) return null;
        var from=sources.get(source);
        var to=receivers.get(receiver);
        if (cart && from.parking!=null && !from.parking.matches(to,amount)) return null;
        if (from.milk<amount || to.capacity-to.milk<amount || to.vat!=(amount>=10000) || !to.vat && to.milk!=0)
            return null;
        return LandBook.milkQuote(menu,core,worker,from.pos,to.pos,amount,cart);
    }
}
