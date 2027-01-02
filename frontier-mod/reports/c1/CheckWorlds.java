import frontier.*;
import java.io.*;
import java.nio.file.Path;
import java.util.zip.InflaterInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

/** Region reader adapted from package A (57ba8a2 ReadSaves). Read-only, inline zlib. */
class CheckWorlds {
    static CompoundTag data(Path world, String name) throws IOException {
        return NbtIo.readCompressed(world.resolve("data/frontier_" + name + ".dat"),
                NbtAccounter.create(8L << 20)).getCompound("data");
    }

    static CompoundTag attachment(Path world, BlockPos chest) throws IOException {
        var file = world.resolve("region/r." + (chest.getX() >> 9) + "." + (chest.getZ() >> 9) + ".mca");
        try (var region = new RandomAccessFile(file.toFile(), "r")) {
            int index = ((chest.getX() >> 4) & 31) + 32 * ((chest.getZ() >> 4) & 31);
            region.seek(index * 4L);
            int location = region.readInt();
            region.seek((location >>> 8) * 4096L);
            int length = region.readInt() - 1;
            if (length <= 0 || length > (location & 255) * 4096 - 5 || region.readByte() != 2)
                throw new IOException("expected inline zlib chunk");
            byte[] compressed = new byte[length];
            region.readFully(compressed);
            try (var in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed)))) {
                return NbtIo.read(in, NbtAccounter.create(32L << 20)).getCompound("neoforge:attachments")
                        .getCompound("frontier:payroll_receipt");
            }
        }
    }

    static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }

    static CompoundTag normalized(CompoundTag value) {
        var copy=value.copy();
        copy.remove("Schema");
        for(Tag item:copy.getList("Towns",10)) ((CompoundTag)item).remove("TownId");
        return copy;
    }

    static void verify(Path world, boolean single, int population) throws IOException {
        var old=data(world,"settlement_roster");
        var roster=SettlementRoster.load(old,null);
        var wages=data(world,"settlement_payroll");
        var book=SettlementPayroll.load(wages,null);
        var observations=data(world,"resident_routines");
        var data=ResidentRoutineData.load(observations,null);
        check(!roster.quarantined()&&!book.quarantined()&&!data.quarantined(),"quarantine "+world);
        check(normalized(roster.save(new CompoundTag(),null)).equals(normalized(old)),"roster loss");
        check(normalized(book.save(new CompoundTag(),null)).equals(normalized(wages)),"ledger loss");
        check(normalized(data.save(new CompoundTag(),null)).equals(normalized(observations)),"observation loss");
        Path dump=world.getParent().resolve("proof").resolve(world.getFileName());
        java.nio.file.Files.createDirectories(dump);
        for(String filename:new String[]{"settlement_roster","settlement_payroll","resident_routines"}) {
            var file=world.resolve("data/frontier_"+filename+".dat");
            java.nio.file.Files.copy(file,dump.resolve(file.getFileName()),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        for(var t:roster.towns()) {
            var raw=attachment(world,BlockPos.of(t.treasury()));
            NbtIo.writeCompressed(raw,dump.resolve("receipt-"+t.core()+".nbt"));
            check(raw.contains("ByCore")!=single,"receipt format");
            var tag=TreasuryReceipts.read(raw,t.core());
            var proof=SettlementPayroll.readSnapshot(tag);
            check(proof.core()==t.core()&&proof.owner().equals(t.owner()),"receipt identity");
            if(single) {
                var other=new SettlementPayroll();
                long key=t.core()+1;
                var promoted=TreasuryReceipts.replace(raw,key,other.writeSnapshot(other.snapshot(key,t.owner())));
                check(TreasuryReceipts.read(promoted,t.core()).equals(tag),"lost single proof");
            }
            book.merge(proof);
            book.merge(proof);
            check(!book.held(t.core()),"unexpected HELD");
            int closed=0;
            for(var account:book.accounts(t.core())) {
                if(account.status()==SettlementPayroll.Status.CLOSED) { closed++;continue; }
                check(book.settle(t.core(),account.npc(),account.settledDay(),64,2,64L)==SettlementPayroll.Outcome.SKIPPED,"replay");
            }
            if(single)check(closed==3&&book.writtenOff(t.core())==256&&book.paidTotal(t.core())==256,"legacy history");
            for(var person:t.residents()) {
                var id=person.npc();
                var v=t.vacancy(person.vacancy());
                check(t.homes().contains(v.bed())&&roster.inhabitant(t,v.id()).equals(person)&&roster.townOf(id)==t,"indices");
                check(book.account(id).core()==t.core()&&data.observation(id).core()==t.core(),"joins");
                check(java.nio.file.Files.isRegularFile(world.resolve("easy_npc/npcs/"+id+".npc.nbt")),"NPC file");
            }
            System.out.printf("%s town=%s core=%d living=%d closed=%d paid=%d writtenOff=%d rev=%d proofAccounts=%d single=%b replay=SKIPPED%n",
                world.getFileName(),t.id(),t.core(),t.residents().size(),closed,book.paidTotal(t.core()),book.writtenOff(t.core()),
                proof.rev(),proof.accounts().size(),single);
        }
        check(roster.towns().getFirst().residents().size()==population,"population");
        check(normalized(book.save(new CompoundTag(),null)).equals(normalized(wages)),"merge or replay changed ledger");
    }

    public static void main(String[] args) throws IOException {
        Path dir=Path.of("build/c1");
        verify(dir.resolve("legacy"),true,1);
        verify(dir.resolve("combined"),false,1);
        var seed=dir.resolve("seed");
        verify(seed,false,16);
        var expanded=dir.resolve("expand");
        var original=SettlementRoster.load(data(seed,"settlement_roster"),null);
        var current=SettlementRoster.load(data(expanded,"settlement_roster"),null);
        for(var old:original.towns()) {
            var now=current.town(old.id());
            check(now.core()==old.core()&&now.owner().equals(old.owner())&&now.treasury().equals(old.treasury())
                  &&now.homes().containsAll(old.homes())&&now.vacancies().containsAll(old.vacancies())
                  &&now.residents().containsAll(old.residents()),"16 lost or changed");
        }
        if(args.length==1 && args[0].equals("pre-restart")) {
            verify(expanded,false,30);
            return;
        }
        for(String step:new String[]{"expand","first","second"}) {
            Path world=dir.resolve(step);
            verify(world,false,30);
            check(data(world,"settlement_roster").equals(data(expanded,"settlement_roster")),"roster changed");
            check(data(world,"settlement_payroll").equals(data(expanded,"settlement_payroll")),"ledger changed");
            var chest=BlockPos.of(current.towns().getFirst().treasury());
            check(attachment(world,chest).equals(attachment(expanded,chest)),"receipt changed");
            try(var npcs=java.nio.file.Files.list(world.resolve("easy_npc/npcs"))) {
                check(npcs.filter(f->f.toString().endsWith(".npc.nbt")).count()==31,"NPC count");
            }
        }
        System.out.println("C1 FILES PASS 16->30 with unchanged originals, 30+1 x2, receipts, history and replay");
    }
}
