package frontier.client;

import frontier.LandBook;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.LandBook.Action.*;

/** Only the two public delivery permissions. A confirmation belongs to one exact reply. */
public record WarehouseSupplyView(UUID parcel,long signature,List<Bin> bins,boolean writable) {
    public record Bin(BlockPos pos,boolean enabled,boolean canChange,String reason) {}

    public static WarehouseSupplyView read(CompoundTag page) {
        if (page==null || !page.contains("Supply",Tag.TAG_COMPOUND)) return null;
        String action=page.getString("Action");
        if (!INSPECT.name().equals(action) && !CONNECT_BIN.name().equals(action)
                && !DISCONNECT_BIN.name().equals(action)) return null;
        var supply=page.getCompound("Supply");
        if (!supply.hasUUID("Parcel")) return null;
        UUID parcel=supply.getUUID("Parcel");
        if (LandBook.NONE.equals(parcel) || page.hasUUID("Parcel") && !parcel.equals(page.getUUID("Parcel"))) return null;
        var rows=supply.getList("Bins",Tag.TAG_COMPOUND);
        if (rows.size()!=2) return null;
        var bins=new ArrayList<Bin>(2);
        for (int i=0;i<2;i++) {
            var row=rows.getCompound(i);
            if (!row.contains("Pos",Tag.TAG_LONG) || !row.contains("Enabled",Tag.TAG_BYTE)
                    || row.contains("CanChange") && !row.contains("CanChange",Tag.TAG_BYTE)) return null;
            bins.add(new Bin(BlockPos.of(row.getLong("Pos")),row.getBoolean("Enabled"),
                    row.getBoolean("CanChange"),row.getString("Reason")));
        }
        if (bins.getFirst().pos().equals(bins.getLast().pos())) return null;
        long signature=supply.contains("Signature",Tag.TAG_LONG)?supply.getLong("Signature"):0;
        return new WarehouseSupplyView(parcel,signature,List.copyOf(bins),
                signature!=0 && page.getBoolean("Success") && !page.contains("Error"));
    }

    public boolean allowed(int index) {
        return writable && index>=0 && index<bins.size() && bins.get(index).canChange();
    }

    public LandBook.Request change(int menu,BlockPos center,int index,CompoundTag latest) {
        if (!allowed(index) || !equals(read(latest))) return null;
        var bin=bins.get(index);
        return new LandBook.Request(menu,bin.enabled()?DISCONNECT_BIN:CONNECT_BIN,center,
                bin.pos(),bin.pos(),parcel,signature,index);
    }

    public static LandBook.Request inspect(int menu,BlockPos center,BlockPos selected) {
        return new LandBook.Request(menu,INSPECT,center,selected,selected,LandBook.NONE,0,0);
    }
}
