package frontier;

import java.io.*;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.level.ChunkPos;

/** In-memory fixtures. Uses the real MC tag reader/writer, no server or world. */
public final class VisitorHoldTest {
    private static final String DIM="minecraft:overworld";
    private static final int VERSION=3955;
    private static final ChunkPos CHUNK=new ChunkPos(200,200);
    private static final UUID OWNER=new UUID(1198,1);
    private static final BlockPos SITE=new BlockPos(3202,200,3207);
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("case "+(checks+1));
        checks++;
    }
    private static VisitorIdentity id(int n) { return new VisitorIdentity(new UUID(1245,n),OWNER,DIM,SITE); }
    private static CompoundTag row(int n) {
        var tag=new CompoundTag();
        tag.putUUID("UUID",id(n).npc());
        tag.putString("id","easy_npc:humanoid");
        tag.putString("CustomIdentifier",id(n).marker().toString());
        var nested=new CompoundTag();
        nested.putInt("uses",n);
        tag.put("example",nested);
        return tag;
    }
    private static CompoundTag root(CompoundTag... rows) {
        var root=new CompoundTag();
        root.putIntArray("Position",new int[]{200,200});
        root.putInt("DataVersion",VERSION);
        var list=new ListTag();
        for (var row:rows) list.add(row);
        root.put("Entities",list);
        return root;
    }
    private static CompoundTag roundtrip(CompoundTag root) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try (var out=new DataOutputStream(bytes)) { NbtIo.write(root,out); }
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
    }
    public static void main(String[] args) throws Exception {
        StorageSites.verify();
        var original=java.nio.file.Files.readAllLines(java.nio.file.Path.of(args[0]));
        check(original.size()==8);
        for (var entry:original.subList(2,8)) {
            var fields=entry.split(" ");
            var identity=new VisitorIdentity(UUID.fromString(fields[0].substring(3)),OWNER,DIM,SITE);
            check(fields[1].equals("marker="+identity.marker()));
        }
        var registry=new VisitorRecoveryRegistry();
        for (int i=1;i<=6;i++) registry.begin(id(i),null);
        Function<UUID,VisitorIdentity> resolve=uuid->registry.get(uuid)==null?null:registry.get(uuid).id();
        var hold=new VisitorHold();
        var raw=root(row(1),row(2),row(3),row(4),row(5),row(6));
        var input=roundtrip(raw);
        CompletableFuture.runAsync(()->hold.capture(CHUNK,input,VERSION)).join();
        input.getList("Entities",10).getCompound(0).getCompound("example").putInt("uses",99);
        var full=hold.merge(CHUNK,null,VERSION,DIM,resolve);
        check(raw.equals(roundtrip(full)));
        full.getList("Entities",10).clear();
        check(raw.equals(hold.merge(CHUNK,root(),VERSION,DIM,resolve)));
        check(raw.equals(hold.merge(CHUNK,raw,VERSION,DIM,resolve)));
        check(hold.merge(CHUNK,null,VERSION,"minecraft:the_nether",resolve)==null);
        check(hold.merge(CHUNK,null,VERSION,DIM,u->null)==null);
        check(hold.merge(CHUNK,null,VERSION,DIM,u->new VisitorIdentity(u,new UUID(1,1),DIM,SITE))==null);
        check(hold.merge(new ChunkPos(201,200),null,VERSION,DIM,resolve)==null);
        var live=row(1);
        live.putString("id","minecraft:pig");
        var nested=new ListTag();
        nested.add(row(2));
        live.put("Passengers",nested);
        var next=root(live);
        var merged=hold.merge(CHUNK,next,VERSION,DIM,resolve);
        check(merged.equals(root(live,row(3),row(4),row(5),row(6))));
        check(next.equals(root(live)));
        var unrelated=row(7);
        unrelated.putString("id","minecraft:sheep");
        hold.capture(CHUNK,root(unrelated,row(1)),VERSION);
        check(hold.merge(CHUNK,null,VERSION,DIM,resolve).equals(root(row(1))));
        var mismatched=row(1);
        mismatched.putString("CustomIdentifier",id(2).marker().toString());
        for (var broken:new CompoundTag[]{null,root(row(1),row(1)),root(live,row(2)),root(row(9)),
                root(mismatched),root(unrelated),root()}) {
            hold.capture(CHUNK,broken,VERSION);
            check(hold.merge(CHUNK,null,VERSION,DIM,resolve)==null);
        }
        hold.capture(CHUNK,raw,VERSION-1);
        check(!hold.has(CHUNK.toLong()));
        hold.capture(new ChunkPos(199,200),raw,VERSION);
        check(!hold.has(new ChunkPos(199,200).toLong()));
        hold.capture(CHUNK,raw,VERSION);
        try {
            hold.merge(CHUNK,root(),VERSION+1,DIM,resolve);
            throw new AssertionError("wrong version accepted");
        } catch (IllegalStateException expected) { checks++; }
        hold.unload(CHUNK.toLong());
        check(!hold.has(CHUNK.toLong()) && hold.merge(CHUNK,null,VERSION,DIM,resolve)==null);
        for (int i=0;i<1000;i++) {
            hold.capture(CHUNK,roundtrip(raw),VERSION);
            check(raw.equals(hold.merge(CHUNK,null,VERSION,DIM,resolve)));
            hold.unload(CHUNK.toLong());
        }
        System.out.println("VisitorHold local NBT checks="+checks+" repeated=1000");
    }
}
