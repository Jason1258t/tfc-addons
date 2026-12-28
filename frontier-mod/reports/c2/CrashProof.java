import frontier.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32C;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

/** Independent cross-check of the saved projections, journal and Anvil attachment. */
public class CrashProof extends CheckWorlds {
    static final long CORE=new BlockPos(2,200,2).asLong(), OTHER=new BlockPos(11,200,2).asLong();
    static final BlockPos CHEST=new BlockPos(4,200,2);
    static final Path OUTPUT=Path.of("build/c2/proof");

    static CompoundTag journal(Path file) throws IOException {
        var in=new DataInputStream(Files.newInputStream(file));
        int checksum=in.readInt();
        var bytes=in.readAllBytes();
        in.close();
        var crc=new CRC32C();
        crc.update(bytes);
        check((int)crc.getValue()==checksum,"checksum");
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes)));
    }

    static void export(String step) throws IOException {
        var run=Path.of("build/c2/servers",step);
        check(Files.isRegularFile(run.resolve("complete")),"incomplete "+step);
        var world=run.resolve("world");
        var dir=Files.createDirectories(OUTPUT.resolve(step));
        for (String part:List.of("roster","payroll","journal")) {
            String name="frontier_settlement_"+part+".dat";
            Files.copy(world.resolve("data").resolve(name),dir.resolve(name),StandardCopyOption.REPLACE_EXISTING);
        }
        NbtIo.writeCompressed(attachment(world,CHEST),dir.resolve("attachment.nbt"));
    }

    static CompoundTag tag(Path file) throws IOException {
        return NbtIo.readCompressed(file,NbtAccounter.create(8L<<20));
    }

    static void verify(Path base) throws IOException {
        CompoundTag pending=null,proof=null;
        for (String step:List.of("second","cut","recover","repeat")) {
            var dir=base.resolve(step);
            var journal=journal(dir.resolve("frontier_settlement_journal.dat"));
            var r=tag(dir.resolve("frontier_settlement_roster.dat")).getCompound("data");
            var b=tag(dir.resolve("frontier_settlement_payroll.dat")).getCompound("data");
            long g=journal.getLong("Generation");
            var roster=SettlementRoster.load(r,null);
            var book=SettlementPayroll.load(b,null);
            var town=roster.town(CORE);
            boolean cut=step.equals("cut"),held=step.equals("recover")||step.equals("repeat");
            check(!roster.quarantined() && !book.quarantined() && town.residents().size()==30,"roster");
            check(book.held(CORE)==held && !book.held(OTHER) && book.paidTotal(CORE)==2880
                    && book.writtenOff(CORE)==0 && book.accounts(CORE).stream().mapToLong(SettlementPayroll.Account::owed).sum()==64,"balance");
            check(r.getLong("Generation")==g-(cut?1:0) && b.getLong("Generation")==r.getLong("Generation"),"generation");
            r.putLong("Generation",g);
            b.putLong("Generation",g);
            check(r.equals(journal.getCompound("Roster")) && b.equals(journal.getCompound("Payroll")),"journal");
            var chunk=tag(dir.resolve("attachment.nbt"));
            var main=TreasuryReceipts.read(chunk,CORE);
            if (proof==null) proof=main;
            check(proof.equals(main),"main receipt changed");
            var other=SettlementPayroll.readSnapshot(TreasuryReceipts.read(chunk,OTHER));
            check(other.paidTotal()==(held?192:128) && book.paidTotal(OTHER)==other.paidTotal(),"neighbour proof");
            var evidence=journal.getList("Evidence",10).stream().map(CompoundTag.class::cast)
                    .filter(row->row.getUUID("TownId").equals(town.id())).findFirst().orElseThrow();
            check(evidence.getCompound("Proof").equals(main),"before proof");
            var intent=evidence.getCompound("Pending");
            if (cut) {
                pending=intent;
                var r0=town.resident(intent.getUUID("Contract"));
                check(intent.getLong("Period")==3 && intent.getLong("Due")==64 && r0.vacancy().equals(intent.getUUID("Vacancy"))
                        && Arrays.equals(intent.getIntArray("Slots"),new int[]{0,2,40,1}),"intent");
            }
            check(pending==null ? intent.isEmpty() : pending.equals(intent),"intent lost");
            System.out.printf("PASS %s journal=%d saved=%d mainProof=%d paid=2880 owed=64 HELD=%b otherPaid=%d pending=%s%n",
                    step,g,g-(cut?1:0),main.getLong("Rev"),held,other.paidTotal(),intent);
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length==0) {
            for (String step:List.of("second","cut","recover","repeat")) export(step);
            verify(OUTPUT);
        } else try (var zip=FileSystems.newFileSystem(Path.of(args[0]))) { verify(zip.getPath("/")); }
    }
}
