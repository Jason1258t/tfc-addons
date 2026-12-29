package frontier;

import frontier.DairyPens.Pen;
import frontier.DairyTfc.Milk;
import frontier.MilkVatLayout.Part;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

/** Real settlement codec and compressed NBT in separate JVMs. No chunks, block entities or NPCs. */
final class PenChecks {
    private static final BlockPos CORE=new BlockPos(-29,113,26);
    private static final Milk[] KINDS={Milk.COW,Milk.GOAT,Milk.YAK};
    private static final int[] VOLUMES={4000,10000,60000,180000,225000};
    private static int rejected;

    private static UUID id(int n) {return new UUID(18,n);}
    private static void check(boolean ok,String label) {if (!ok) throw new AssertionError(label);}

    // Two keepers. The first uses three separate receivers with the same rectangle and reversed corners.
    private static Pen pen(int n,int corner) {
        int keeper=n/3;
        var a=CORE.offset(keeper*13-11,0,3);
        var b=a.offset(7,0,5);
        var low=CORE.offset(6*n-12,0,-12);
        var receiver=low;
        var destination=DairyDestination.BARREL;
        if (n!=0) {
            int width=Math.min(n,3),height=n+1;
            var high=low.offset(width-1,height-1,width-1);
            receiver=low.offset((corner&1)*(width-1),0,(corner>>1)*(width-1));
            var tap=receiver;
            var shape=MilkVatLayout.scan(tap,p->p.equals(tap)?Part.TAP:
                    p.getX()>=low.getX() && p.getX()<=high.getX() && p.getY()>=low.getY() && p.getY()<=high.getY()
                            && p.getZ()>=low.getZ() && p.getZ()<=high.getZ()?Part.SECTION:Part.OTHER);
            check(shape.capacity()==VOLUMES[n] && shape.sections().size()==width*width*height,"layout "+n);
            destination=new DairyDestination(id(500+n),low,shape.capacity());
        }
        return new Pen(id(100+n),id(1),id(2),CORE,id(200+keeper),id(300+keeper),CORE.west(2+keeper*4),
                receiver,n%2==0?a:b,n%2==0?b:a,KINDS[n%3],destination);
    }

    private static CompoundTag save(DairyPens data) {return data.save(new CompoundTag(),null);}
    private static CompoundTag row(CompoundTag root,int n) {return root.getList("Pens",Tag.TAG_COMPOUND).getCompound(n);}

    private static CompoundTag sample(int corner) {
        var data=new DairyPens();
        for (int n=0;n<VOLUMES.length;n++) data.add(pen(n,corner));
        check(data.isDirty(),"added assignments not marked dirty");
        var root=save(data);
        check(root.getInt("Schema")==1 && root.getList("Pens",Tag.TAG_COMPOUND).size()==5,"journal header");
        for (int n=0;n<VOLUMES.length;n++) {
            var t=row(root,n);
            check(t.hasUUID("Pen") && id(100+n).equals(t.getUUID("Pen")) && t.contains("Species",Tag.TAG_INT)
                    && t.getInt("Species")==n%3 && t.getInt("Capacity")==VOLUMES[n],"wire fields "+n);
            check(n==0?!t.contains("Tap") && !t.contains("Low"):
                    t.getUUID("Tap").equals(id(500+n)) && t.getLong("Low")==CORE.offset(6*n-12,0,-12).asLong(),"tap "+n);
        }
        return root;
    }

    private static DairyPens read(CompoundTag root) {
        var before=root.copy();
        var data=DairyPens.load(root);
        check(!data.quarantined() && !data.isDirty() && before.equals(root),"mutation on load");
        return data;
    }

    private static void verify(CompoundTag root,int corner) {
        var expected=sample(corner);
        check(root.equals(expected),"cold journal "+corner);
        var data=read(root);
        for (int n=0;n<VOLUMES.length;n++) {
            var p=pen(n,corner);
            check(p.equals(data.find(p.worker(),p.milk())) && p.equals(data.receiver(p.receiver()))
                    && data.assigned(p.worker()),"lookup "+n);
        }
        check(expected.equals(save(data)),"round trip");
        var goat=pen(1,corner);
        data.remove(goat);
        var resumed=read(save(data));
        check(resumed.find(goat.worker(),Milk.GOAT)==null && resumed.receiver(goat.receiver())==null
                && resumed.assigned(goat.worker()),"single release");
        for (int n:new int[]{0,2,3,4}) {
            var p=pen(n,corner);
            check(p.equals(resumed.find(p.worker(),p.milk())),"other order lost "+n);
        }
        resumed.add(goat);
        check(goat.equals(read(save(resumed)).receiver(goat.receiver())),"reattach after release");
    }

    private static void legacy() {
        var old=sample(0);
        // Original one-species saves only had an oak barrel. Intermediate saves added Species before vat data.
        var rows=old.getList("Pens",Tag.TAG_COMPOUND);
        while (rows.size()>1) rows.remove(1);
        var t=row(old,0);
        t.remove("Capacity");
        t.remove("Species");
        for (var milk:KINDS) {
            if (milk!=Milk.COW) t.putInt("Species",milk.ordinal());
            var data=read(old);
            var p=data.find(id(300),milk);
            check(p!=null && p.destination().equals(DairyDestination.BARREL) && p.destination().capacity()==4000,
                    "legacy "+milk);
            var migrated=save(data);
            var saved=row(migrated,0);
            check(saved.getInt("Capacity")==4000 && saved.contains("Species",Tag.TAG_INT)
                    && saved.getInt("Species")==milk.ordinal() && !saved.contains("Tap") && !saved.contains("Low")
                    && p.equals(read(migrated).find(id(300),milk)),"migration "+milk);
        }
    }

    private static void reject(CompoundTag root,String label) {
        var before=root.copy();
        var data=DairyPens.load(root);
        check(data.quarantined() && !data.isDirty(),"expected quarantine "+label);
        check(data.find(id(300),Milk.COW)==null && data.receiver(pen(0,0).receiver())==null,"partial read "+label);
        try {
            data.remove(pen(0,0));
            throw new AssertionError("writable "+label);
        } catch (IllegalStateException expected) { }
        root.remove("Pens");
        check(before.equals(save(data)) && !data.isDirty(),"damaged journal overwritten "+label);
        rejected++;
    }

    private static void corruption() {
        var good=sample(3);
        for (String key:List.of("Core","Work","First","Last","Receiver","Low","Capacity","Tap","Pen","Town","Owner",
                "Vacancy","Worker")) {
            var missing=good.copy();
            row(missing,4).remove(key);
            reject(missing,"missing "+key);
            var wrong=good.copy();
            row(wrong,4).putString(key,"invalid");
            reject(wrong,"wrong type "+key);
        }
        for (String key:List.of("Tap","Pen","Town","Owner","Vacancy","Worker")) {
            var bad=good.copy();
            row(bad,4).putUUID(key,LandBook.NONE);
            reject(bad,"zero "+key);
        }
        for (int n:new int[]{-1,3,Integer.MAX_VALUE}) {
            var bad=good.copy();
            row(bad,4).putInt("Species",n);
            reject(bad,"species "+n);
        }
        var wrongSpecies=good.copy();
        row(wrongSpecies,4).putByte("Species",(byte)1);
        reject(wrongSpecies,"wrong species type");
        for (int n:new int[]{0,4000,5000,224999,225001}) {
            var bad=good.copy();
            row(bad,4).putInt("Capacity",n);
            reject(bad,"tap capacity "+n);
        }
        for (int n=1;n<VOLUMES.length;n++) {
            var tap=pen(n,3).receiver();
            for (var pos:List.of(tap.above(),tap.east(),tap.south())) {
                var bad=good.copy();
                row(bad,n).putLong("Receiver",pos.asLong());
                reject(bad,"tap not a lower corner "+n+" "+pos);
            }
        }
        var middle=good.copy();
        row(middle,4).putLong("Receiver",pen(4,3).receiver().west().asLong());
        reject(middle,"tap in middle of edge");
        // Keep only one assignment for the second worker so that a collision cannot instead
        // trip an inconsistent pair of assignments for that same worker.
        var twoWorkers=good.copy();
        twoWorkers.getList("Pens",Tag.TAG_COMPOUND).remove(4);
        read(twoWorkers);
        for (String key:List.of("Pen","Tap","Vacancy","Work")) {
            var conflict=twoWorkers.copy();
            row(conflict,3).put(key,row(conflict,1).get(key).copy());
            reject(conflict,"collision "+key);
        }
        var duplicate=good.copy();
        row(duplicate,2).putInt("Species",Milk.GOAT.ordinal());
        reject(duplicate,"same species for worker");
        var reused=twoWorkers.copy();
        // Receiver must be a valid corner of each size even when the two layouts have different widths.
        for (String key:List.of("Receiver","Low")) row(reused,3).putLong(key,row(reused,2).getLong("Receiver"));
        reject(reused,"duplicate receiver with different taps");
        for (String key:List.of("Owner","Town","Vacancy")) {
            var changed=good.copy();
            row(changed,2).putUUID(key,id(999));
            reject(changed,"different "+key+" for same worker");
        }
        var shifted=good.copy();
        row(shifted,2).putLong("First",pen(2,3).first().east().asLong());
        reject(shifted,"different rectangle for same worker");
        var overlap=twoWorkers.copy();
        row(overlap,3).putLong("Last",pen(0,3).last().asLong());
        reject(overlap,"two workers share a cell");
        var tooWide=twoWorkers.copy();
        row(tooWide,3).putLong("First",pen(3,3).last().east(16).asLong());
        reject(tooWide,"17 blocks in a row");
        var wrongLayer=twoWorkers.copy();
        row(wrongLayer,3).putLong("Last",pen(3,3).last().above().asLong());
        reject(wrongLayer,"mixed layers");
        var distant=twoWorkers.copy();
        row(distant,3).putLong("Work",CORE.north(64).asLong());
        reject(distant,"work beyond reach");
        var unknown=good.copy();
        unknown.putInt("Schema",2);
        reject(unknown,"future schema");
    }

    public static void main(String[] args) throws Exception {
        var file=Path.of(args[1]);
        if ("penSeed".equals(args[0])) {
            var root=new CompoundTag();
            for (int corner=0;corner<4;corner++) root.put("Corner"+corner,sample(corner));
            NbtIo.writeCompressed(root,file);
            System.out.println("PASS pen JVM1 two workers, three species, barrel and four scanned vat shapes");
        } else {
            var root=NbtIo.readCompressed(file,NbtAccounter.create(1<<20));
            for (int corner=0;corner<4;corner++) verify(root.getCompound("Corner"+corner),corner);
            legacy();
            corruption();
            Files.delete(file);
            System.out.println("PASS pen JVM2 cold NBT, all corners, species release, legacy barrel, quarantine="+rejected);
        }
    }
}
