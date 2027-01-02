package frontier.devtest;

import frontier.LandBook;
import frontier.client.WarehouseSupplyView;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import static frontier.LandBook.Action.*;

/** Synthetic INSPECT replies and the exact client request factory. No world, player or server. */
public final class WarehouseSupplyProtocol {
    private static final UUID PARCEL=new UUID(1,2);
    private static final int MENU=21;
    private static final BlockPos CENTER=new BlockPos(-27,72,48), ROOF=CENTER.offset(2,3,2),
            A=CENTER.offset(1,0,3), B=CENTER.offset(3,0,3);

    private static CompoundTag bin(BlockPos pos,boolean enabled,boolean change) {
        var row=new CompoundTag();
        row.putLong("Pos",pos.asLong());
        row.putBoolean("Enabled",enabled);
        row.putBoolean("CanChange",change);
        row.putString("Reason",change?"":"busy");
        return row;
    }
    private static CompoundTag page(long signature,CompoundTag first,CompoundTag second) {
        var rows=new ListTag();
        rows.add(first);rows.add(second);
        var supply=new CompoundTag();
        supply.putUUID("Parcel",PARCEL);
        supply.putLong("Signature",signature);
        supply.put("Bins",rows);
        var page=new CompoundTag();
        page.putString("Action",INSPECT.name());
        page.putBoolean("Success",true);
        page.putUUID("Parcel",PARCEL);
        page.put("Supply",supply);
        return page;
    }
    private static void check(boolean ok,String step) {
        if (!ok) throw new AssertionError(step);
    }
    public static void main(String[] args) {
        var first=bin(A,false,true);
        var second=bin(B,true,true);
        var initial=page(17,first,second);
        var view=WarehouseSupplyView.read(initial);
        check(new LandBook.Request(MENU,INSPECT,CENTER,ROOF,ROOF,LandBook.NONE,0,0)
                .equals(WarehouseSupplyView.inspect(MENU,CENTER,ROOF)),"inspect original roof");
        check(new LandBook.Request(MENU,CONNECT_BIN,CENTER,A,A,PARCEL,17,0)
                .equals(view.change(MENU,CENTER,0,initial)),"connect exact A");
        check(new LandBook.Request(MENU,DISCONNECT_BIN,CENTER,B,B,PARCEL,17,1)
                .equals(view.change(MENU,CENTER,1,initial)),"disconnect exact B");
        check(view.change(MENU,CENTER,2,initial)==null && view.change(MENU,CENTER,-1,initial)==null,"index");
        check(view.change(MENU,CENTER,0,page(18,first,second))==null,"stale signature");
        check(view.change(MENU,CENTER,1,page(17,second,first))==null,"swapped");
        check(view.change(MENU,CENTER,0,page(17,bin(ROOF,false,true),second))==null,"address changed");
        check(view.change(MENU,CENTER,0,page(17,bin(A,true,true),second))==null,"state changed");
        var blocked=page(17,bin(A,false,false),second);
        var locked=WarehouseSupplyView.read(blocked);
        check(view.change(MENU,CENTER,0,blocked)==null && locked.change(MENU,CENTER,0,blocked)==null
                && locked.change(MENU,CENTER,1,blocked)!=null && "busy".equals(locked.bins().getFirst().reason()),
                "permission revoked only for A");
        var unavailable=bin(A,false,false);
        unavailable.remove("CanChange"); // review() can fail before the server sets the flag.
        var partial=page(17,unavailable,second);
        var restricted=WarehouseSupplyView.read(partial);
        check(!restricted.allowed(0) && restricted.allowed(1),"omitted permission affects only A");
        var rejected=blocked.copy();
        rejected.putString("Error","stale");
        rejected.putBoolean("Success",false);
        var diagnostic=WarehouseSupplyView.read(rejected);
        check(diagnostic.bins().size()==2 && diagnostic.change(MENU,CENTER,1,rejected)==null,"read only");
        var changed=page(18,bin(A,true,true),second);
        changed.putString("Action",CONNECT_BIN.name());
        var next=WarehouseSupplyView.read(changed);
        check(view.change(MENU,CENTER,0,changed)==null && next.bins().getLast().equals(view.bins().getLast())
                && new LandBook.Request(MENU,DISCONNECT_BIN,CENTER,A,A,PARCEL,18,0)
                .equals(next.change(MENU,CENTER,0,changed)),"fresh page and independent B");
        var invalid=initial.copy();
        invalid.getCompound("Supply").putUUID("Parcel",new UUID(2,1));
        check(WarehouseSupplyView.read(invalid)==null,"parcel mismatch");
        check(WarehouseSupplyView.read(page(17,first,first))==null,"duplicate position");
        check(!WarehouseSupplyView.read(page(0,first,second)).allowed(1),"unsigned page");
        first.remove("Pos");
        check(WarehouseSupplyView.read(initial)==null && view.change(MENU,CENTER,0,initial)==null,"mutated page");
        System.out.println("PASS WarehouseSupplyProtocol synthetic replies, exact requests and stale confirmations");
    }
}
