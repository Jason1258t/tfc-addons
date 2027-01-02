package frontier;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import static frontier.VisitorRules.*;

public final class SaleChecks {
    private static final long BOOK=73;
    private static final UUID OWNER=new UUID(11,1), SUPPLIER=new UUID(11,2), BROKER=new UUID(11,3);
    private static final Map<String,String> groups=Map.of("sup_buy_rope","textiles","sup_buy_wool_cloth","textiles",
            "brk_buy_copper_ingot","metal","brk_buy_oak_planks","wood","brk_buy_treated_hide","leather","brk_buy_flux","minerals");
    private static int assertions;
    private static void check(boolean ok,String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }
    private static UUID marker(UUID npc,String lot) {
        return UUID.nameUUIDFromBytes(("frontier:market_trade/"+npc+"/"+lot).getBytes(StandardCharsets.UTF_8));
    }
    private static void plans() {
        for (String role:List.of(ROLE_TRADER_SUPPLIER,ROLE_TRADER_BROKER)) for (int deals:new int[]{0,50,200}) {
            var npc=role.equals(ROLE_TRADER_BROKER)?BROKER:SUPPLIER;
            var plan=MarketCatalog.bundled().plan(role,deals);
            int size=plan.lots().size();
            for (int slot=0;slot<size;slot++) {
                var lot=plan.lots().get(slot);
                var action=marker(npc,lot.id());
                check(lot.buyback()==groups.containsKey(lot.id()),"catalog direction");
                int max=lot.maxUses(plan.tier());
                for (int use=0;use<=max+1;use++) {
                    var proof=new SaleHistory.Proof(npc,role,size,slot,action,use);
                    check((proof.resolve()==lot)==(lot.buyback() && use>=1 && use<=max),"wrong lot/use "+lot.id());
                }
                check(new SaleHistory.Proof(npc,ROLE_GUEST,size,slot,action,1).resolve()==null,"guest");
                check(new SaleHistory.Proof(npc,role,size,(slot+1)%size,action,1).resolve()==null,"slot");
                check(new SaleHistory.Proof(OWNER,role,size,slot,action,1).resolve()==null,"swapped visitor");
                check(new SaleHistory.Proof(npc,role,1,slot,action,1).resolve()==null,"injected list");
            }
        }
    }

    private static CompoundTag row(String role,int slot) {
        var npc=role.equals(ROLE_TRADER_BROKER)?BROKER:SUPPLIER;
        var lot=MarketCatalog.bundled().plan(role,0).lots().get(slot);
        var row=new SaleHistory.Proof(npc,role,6,slot,marker(npc,lot.id()),1).save();
        row.putString("Category",groups.getOrDefault(lot.id(),"textiles"));
        return row;
    }
    private static CompoundTag tag(CompoundTag... rows) {
        var root=new CompoundTag();
        var history=new CompoundTag();
        history.putInt("Version",1);
        history.putUUID("Owner",OWNER);
        history.putLong("Book",BOOK);
        var list=new ListTag();
        for (var r:rows) list.add(r);
        history.put("Sales",list);
        root.put("SaleHistory",history);
        return root;
    }
    private static Set<String> read(CompoundTag root) {
        var sales=new SaleHistory();
        sales.load(root,BOOK,OWNER);
        return sales.categories();
    }
    private static void corrupt(Consumer<CompoundTag> edit) {
        var bad=row(ROLE_TRADER_BROKER,0);
        edit.accept(bad);
        check(read(tag(bad,row(ROLE_TRADER_BROKER,1))).equals(Set.of("wood")),"invalid proof counted");
    }
    public static void main(String[] args) {
        plans();
        var rope=row(ROLE_TRADER_SUPPLIER,4);
        var cloth=row(ROLE_TRADER_SUPPLIER,5);
        var copper=row(ROLE_TRADER_BROKER,0);
        var wood=row(ROLE_TRADER_BROKER,1);
        check(read(tag(rope,cloth,rope.copy())).equals(Set.of("textiles")),"duplicate textiles");
        check(read(tag(rope,copper,wood)).equals(Set.of("metal","wood","textiles")),"historical visits");
        check(read(tag(row(ROLE_TRADER_BROKER,4),row(ROLE_TRADER_SUPPLIER,3))).isEmpty(),"player purchases");
        var sales=new SaleHistory();
        sales.load(tag(rope,copper,wood,row(ROLE_TRADER_BROKER,2),row(ROLE_TRADER_BROKER,3)),BOOK,OWNER);
        check(sales.categories().equals(Set.of("metal","wood","textiles","leather","minerals")),"all groups");
        var saved=new CompoundTag();
        sales.save(saved,BOOK,OWNER);
        check(!saved.contains("ActiveNpcs") && !saved.contains("TradeReceipts")
                && read(saved).equals(sales.categories()),"after retirement and NBT");
        check(saved.getCompound("SaleHistory").getList("Sales",Tag.TAG_COMPOUND).size()==5,"bounded");
        sales.load(saved,BOOK+1,OWNER);
        check(sales.categories().isEmpty(),"foreign position");
        sales.load(saved,BOOK,BROKER);
        check(sales.categories().isEmpty(),"foreign owner");
        var old=new CompoundTag();
        old.putLong("Turnover",Long.MAX_VALUE);
        var receipts=new ListTag();
        receipts.add(copper);
        old.put("TradeReceipts",receipts);
        sales.load(saved,BOOK,OWNER);
        sales.load(old,BOOK,OWNER);
        check(sales.categories().isEmpty(),"legacy counters inferred");
        corrupt(t->t.putUUID("Npc",SUPPLIER));
        corrupt(t->t.putUUID("Action",OWNER));
        corrupt(t->t.putString("Role",ROLE_TRADER_SUPPLIER));
        corrupt(t->t.putString("Category","wood"));
        corrupt(t->t.remove("Slot"));
        corrupt(t->t.putInt("Slot",2));
        corrupt(t->t.putInt("Size",9));
        corrupt(t->t.putInt("Uses",3));
        System.out.println("FRONTIER D3 OFFLINE PASS assertions="+assertions+" buybacks=6 categories=5");
    }
}
