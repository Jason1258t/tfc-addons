package frontier;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.HomeDiskChecks.*;

/** Apply one reviewed change to a fresh NBT image. Never open a world for writing. */
record HomeReloadFaults(String field,String before,String after) {
    private static CompoundTag row(CompoundTag parent,String list,java.util.function.Predicate<CompoundTag> select) {
        var found=parent.getList(list,Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(select).toList();
        if (found.size()!=1) throw new IllegalArgumentException("Expected one "+list+" row, got "+found.size());
        return found.getFirst();
    }

    private void replace(CompoundTag n,String key) {
        if (!Integer.toString(n.getInt(key)).equals(before)) throw new IllegalArgumentException("Wrong initial "+key);
        if (n.contains(key,Tag.TAG_LONG)) n.putLong(key,Long.parseLong(after));
        else n.putInt(key,Integer.parseInt(after));
    }

    void inject(HomeDiskChecks disk,CompoundTag land,CompoundTag roster,CompoundTag payroll) throws Exception {
        var town=row(roster,"Towns",t->t.getLong("Core")==CORE.asLong());
        var job=row(town,"Vacancies",j->j.getLong("Work")==BASE.offset(11,0,0).asLong());
        var npc=row(town,"Residents",n->n.getUUID("Vacancy").equals(job.getUUID("Id")));
        var order=row(land,"Parcels",p->p.contains("HomeOrder")).getCompound("HomeOrder");
        var box=disk.chest(WORK);
        switch (field) {
            case "damage" -> replace(row(box,"Items",i->i.getByte("Slot")==0).getCompound("components"),"minecraft:damage");
            case "glass" -> {
                var glass=row(box,"Items",i->i.getString("id").equals("minecraft:glass"));
                if (glass.getInt("count")!=Integer.parseInt(before) || !after.equals("0"))
                    throw new IllegalArgumentException("Bad control glass");
                box.getList("Items",Tag.TAG_COMPOUND).remove(glass);
            }
            case "done" -> replace(order,"Done");
            case "paid" -> replace(row(payroll,"Accounts",a->a.getUUID("Npc").equals(order.getUUID("Worker"))),"Paid");
            case "bed" -> {
                if (!before.equals("new") || !after.equals("old") || job.getLong("Bed")!=BASE.offset(16,1,6).asLong())
                    throw new IllegalArgumentException("Bad bed control");
                job.putLong("Bed",BASE.offset(8,0,4).asLong());
            }
            case "resident" -> {
                if (!before.equals("A") || !after.equals("B") || !npc.getUUID("Npc").equals(
                        UUID.fromString("eb039bbe-89e6-47cb-b345-50c3c3426d7c")))
                    throw new IllegalArgumentException("Bad resident control");
                npc.putUUID("Npc",new UUID(0,2));
            }
            default -> throw new IllegalArgumentException(field);
        }
    }

    static void run(Path cases,Path move,Path reload) throws Exception {
        var changes=JsonParser.parseString(Files.readString(cases)).getAsJsonArray();
        check(changes.size()==6,"six fault cases");
        var seen=new java.util.HashSet<String>();
        for (var raw:changes) {
            var obj=raw.getAsJsonObject();
            var stage=obj.get("stage").getAsString();
            var fault=new HomeReloadFaults(obj.get("field").getAsString(),obj.get("before").getAsString(),
                    obj.get("after").getAsString());
            check(seen.add(fault.field),"duplicate field");
            var path=switch(stage) {
                case "move" -> move;
                case "reload" -> reload;
                default -> throw new IllegalArgumentException(stage);
            };
            try {
                new HomeDiskChecks(path).verify(stage,fault);
            } catch (AssertionError rejected) {
                // A failed fixture or an unrelated world assertion is not evidence for the requested fault.
                String expected=switch(fault.field) {
                    case "damage" -> "hammer";
                    case "glass" -> "stock {} expected {minecraft:glass=1}";
                    case "done" -> "territory quarantined";
                    case "paid" -> "payroll quarantined";
                    case "bed","resident" -> "settlement journal mismatch";
                    default -> throw new IllegalArgumentException(fault.field);
                };
                if (!expected.equals(rejected.getMessage())) throw rejected;
                System.out.println("PASS rejected "+stage+" "+fault.field+" "+fault.before+" -> "+fault.after+" "+rejected.getMessage());
                continue;
            }
            throw new AssertionError("Undetected "+fault);
        }
    }
}
