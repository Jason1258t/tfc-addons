package frontier;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import static frontier.Territory.require;

/** One rule per player UUID. A new box starts open. Restaurant tickets never use this filter. */
final class MailRules {
    enum Mode {
        ALL("От всех"), TRUSTED("От доверенных"), ORDERS("Только заказы");
        final String label;
        Mode(String label) { this.label=label; }
    }
    enum Relation { TRUST, BLOCK }
    record Contact(String name,Relation relation) {}
    private Mode mode=Mode.ALL;
    private final Map<UUID,Contact> contacts=new LinkedHashMap<>();
    Mode mode() {return mode;}
    void mode(Mode value) {mode=java.util.Objects.requireNonNull(value);}
    Relation relation(UUID owner) {
        var entry=contacts.get(owner);
        return entry==null?null:entry.relation();
    }
    void list(Map<UUID,String> names) {contacts.forEach((id,c)->names.putIfAbsent(id,c.name()));}
    boolean accepts(UUID sender) {
        var status=relation(sender);
        return status!=Relation.BLOCK && (mode==Mode.ALL || mode==Mode.TRUSTED && status==Relation.TRUST);
    }
    void set(UUID sender,String name,Relation value) {
        require(sender!=null && !LandBook.NONE.equals(sender),"Сверьте отправителя");
        if (value==null) { contacts.remove(sender); return; }
        require(name!=null && !name.isBlank() && name.length()<=64 &&
                (contacts.containsKey(sender) || contacts.size()<MailRoutes.LIMIT),"Проверьте список отправителей");
        contacts.put(sender,new Contact(name,value));
    }
    CompoundTag save() {
        var n=new CompoundTag();
        n.putString("Mode",mode.name());
        var rows=new ListTag();
        contacts.forEach((id,c)->{
            var row=new CompoundTag();
            row.putUUID("Player",id);
            row.putString("Name",c.name());
            row.putString("Rule",c.relation().name());
            rows.add(row);
        });
        n.put("Contacts",rows);
        return n;
    }
    void load(CompoundTag n,UUID owner) {
        mode(Mode.valueOf(n.getString("Mode")));
        for (var item:SettlementData.rows(n,"Contacts",MailRoutes.LIMIT)) {
            var row=(CompoundTag)item;
            var id=row.getUUID("Player");
            require(!id.equals(owner) && !contacts.containsKey(id),"Сверьте владельца и список отправителей");
            set(id,row.getString("Name"),Relation.valueOf(row.getString("Rule")));
        }
    }
}
