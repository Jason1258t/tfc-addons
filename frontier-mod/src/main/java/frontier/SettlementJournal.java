package frontier;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32C;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.LoggerFactory;

/**
 * One server-thread writer per dimension. SavedData files are projections of the same
 * forced checkpoint. Only the treasury chunk and NPC storage are outside that commit.
 */
final class SettlementJournal {
    static final String ROSTER="frontier_settlement_roster", PAYROLL="frontier_settlement_payroll";
    private static final int LIMIT=32 << 20;
    private static final long HEAP_LIMIT=128L << 20;
    private static final String FULL="Недостаточно места в ведомости для обеда. Деньги не списаны";
    private long committedBytes, committedHeap;
    private final Path path;
    private final String dimension;
    SettlementRoster roster;
    SettlementPayroll book;
    private final Map<UUID,PayrollEvidence> proofs=new LinkedHashMap<>();
    private boolean batching, dirty;

    static SettlementJournal get(ServerLevel level) {
        var roster=SettlementRoster.disk(level);
        if (roster.journal!=null) return roster.journal;
        var journal=new SettlementJournal(SettlementData.path(level,"frontier_settlement_journal"),
                level.dimension().location().toString(),roster,SettlementPayroll.disk(level));
        level.getDataStorage().set(ROSTER,journal.roster);
        level.getDataStorage().set(PAYROLL,journal.book);
        return journal;
    }

    SettlementJournal(Path path,String dimension,SettlementRoster diskRoster,SettlementPayroll diskBook) {
        this.path=path;
        this.dimension=dimension;
        roster=diskRoster;
        book=diskBook;
        try {
            roster.mutable();
            book.mutable();
            if (!Files.notExists(path,LinkOption.NOFOLLOW_LINKS)) {
                var root=read(path);
                restore(root);
                committedBytes=Files.size(path);
                committedHeap=root.sizeInBytes();
            }
            else if (roster.generation!=0 || book.generation!=0)
                throw new IOException("missing settlement journal");
            else for (long core:book.cores()) if (roster.town(core)==null)
                throw new IOException("missing town for payroll "+core);
            for (var town:roster.towns()) for (var npc:town.privateAccounts.keySet())
                if (book.used(npc)) throw new IOException("private worker in municipal payroll");
            for (var town:roster.towns()) for (var person:town.settlers())
                if (book.used(person.npc())) throw new IOException("non-municipal resident in payroll");
        } catch (IOException | RuntimeException bad) {
            roster=diskRoster;
            book=diskBook;
            lock(bad);
        }
        roster.journal=book.journal=this;
    }

    private void lock(Exception error) {
        for (SettlementData data:List.of(roster,book))
            if (!data.quarantined()) data.quarantine(image(data),error);
    }

    private static CompoundTag image(SettlementData data) { return data.save(new CompoundTag(),null); }

    private void restore(CompoundTag root) throws IOException {
        long generation=SettlementData.number(root,"Generation");
        if (root.getInt("Version")!=1 || !root.contains("Version",Tag.TAG_INT)
                || generation<=0 || !dimension.equals(root.getString("Dimension")))
            throw new IOException("wrong settlement journal header");
        var savedRoster=SettlementRoster.decode(root.getCompound("Roster"),dimension);
        var savedBook=SettlementPayroll.load(root.getCompound("Payroll"),null);
        checkCopy(generation,savedRoster,roster);
        checkCopy(generation,savedBook,book);
        for (var town:roster.towns()) {
            var newer=savedRoster.town(town.id());
            if (newer==null || newer.core()!=town.core() || !newer.owner().equals(town.owner()))
                throw new IOException("settlement journal identity mismatch");
        }
        for (long core:savedBook.cores()) if (savedRoster.town(core)==null)
            throw new IOException("journal payroll without settlement");
        for (long core:book.cores()) if (book.held(core) && !savedBook.held(core))
            throw new IOException("conflicting HELD in SavedData");
        for (Tag item:SettlementData.rows(root,"Evidence",SettlementRoster.MAX_TOWNS)) {
            CompoundTag row=(CompoundTag)item;
            UUID id=row.getUUID("TownId");
            var town=savedRoster.town(id);
            if (town==null || proofs.containsKey(id)) throw new IOException("invalid evidence town");
            proofs.put(id,PayrollEvidence.load(town,savedBook,row));
        }
        if (roster.generation!=generation || book.generation!=generation) {
            LoggerFactory.getLogger("frontier").info("Restoring settlement journal {} over roster {} payroll {}",
                    generation,roster.generation,book.generation);
            savedRoster.setDirty();
            savedBook.setDirty();
        }
        roster=savedRoster;
        book=savedBook;
    }

    private static void checkCopy(long generation,SettlementData saved,SettlementData disk) throws IOException {
        saved.mutable();
        if (saved.generation!=generation || disk.generation>generation
                || disk.generation==generation && !image(saved).equals(image(disk)))
            throw new IOException("inconsistent settlement generation "+generation);
    }

    PayrollEvidence evidence(SettlementRoster.Town town) {
        return proofs.computeIfAbsent(town.id(),id->new PayrollEvidence(town));
    }

    boolean consistent(SettlementRoster.Town town) {
        long core=town.core();
        for (var account:book.accounts(core)) {
            if (account.status()!=SettlementPayroll.Status.OPEN) continue;
            var r=town.resident(account.npc());
            if (r==null || r.phase()!=SettlementRoster.Phase.HIRED && r.phase()!=SettlementRoster.Phase.RETIRING)
                return false;
        }
        for (var r:town.residents()) {
            var a=book.account(r.npc());
            if (a!=null && (a.core()!=core || a.status()!=SettlementPayroll.Status.OPEN)) return false;
            if (r.phase()==SettlementRoster.Phase.HIRED && book.hasBook(core)
                    && (a==null || a.reason()!=SettlementPayroll.Reason.NONE)) return false;
        }
        return true;
    }

    void importLegacy(SettlementRoster.Town town,long day) {
        var hires=town.residents().stream().filter(r->r.phase()==SettlementRoster.Phase.HIRED).toList();
        if (!hires.isEmpty()) atomic(()->{
            for (var r:hires) book.open(town.core(),r.npc(),day-1);
        });
    }

    boolean pending(long core) {
        var town=roster.town(core);
        var evidence=town==null ? null : proofs.get(town.id());
        return evidence!=null && evidence.pending();
    }

    void changed() {
        dirty=true;
        if (!batching) checkpoint();
    }

    // Only group pure in-memory changes. External side effects require an earlier checkpoint.
    void atomic(Runnable action) {
        roster.mutable();
        book.mutable();
        if (batching) throw new IllegalStateException("nested settlement transaction");
        batching=true;
        try {
            action.run();
            if (dirty) checkpoint();
        } catch (RuntimeException error) {
            if (dirty) lock(error);
            throw error;
        } finally {
            batching=false;
        }
    }

    // Fail before begin() or the .sale fence. Existing tickets may draw on the
    // reserve for one real serving. PAYING itself has no cargo and cannot grow it.
    void requireMealBooking() {
        requireMealSpace(1L<<20,8L<<20);
    }

    void requireMealPayment(CompoundTag tray) {
        try {
            // Expected contains the complete serving. Reserve the entire tray,
            // plus room for the bill component, phase changes and outstanding work.
            var out=new DataOutputStream(OutputStream.nullOutputStream());
            NbtIo.write(tray,out);
            requireMealSpace((64L<<10)+out.size(),(512L<<10)+tray.sizeInBytes());
        } catch (IOException bad) {
            throw new IllegalStateException("Не удалось проверить размер порции",bad);
        }
    }

    private void requireMealSpace(long bytes,long heap) {
        roster.mutable();
        book.mutable();
        if (batching || dirty) throw new IllegalStateException("Дождитесь записи ведомости");
        requireSpace(committedBytes,committedHeap,bytes,heap);
    }

    static void requireSpace(long stored,long allocated,long bytes,long heap) {
        if (stored<0 || allocated<0 || bytes<0 || heap<0 || stored>LIMIT-bytes || allocated>HEAP_LIMIT-heap)
            throw new IllegalStateException(FULL);
    }

    private void checkpoint() {
        try {
            long generation=Math.incrementExact(roster.generation);
            roster.generation=book.generation=generation;
            CompoundTag root=new CompoundTag();
            root.putInt("Version",1);
            root.putString("Dimension",dimension);
            root.putLong("Generation",generation);
            root.put("Roster",image(roster));
            root.put("Payroll",image(book));
            ListTag evidence=new ListTag();
            for (var proof:proofs.values()) evidence.add(proof.save());
            root.put("Evidence",evidence);
            committedBytes=write(path,root);
            committedHeap=root.sizeInBytes();
            roster.setDirty();
            book.setDirty();
            dirty=false;
        } catch (IOException | RuntimeException error) {
            lock(error);
            throw new IllegalStateException("settlement journal unavailable",error);
        }
    }

    private static CompoundTag read(Path path) throws IOException {
        long size=Files.size(path);
        if (size<5 || size>LIMIT) throw new IOException("journal length");
        try (var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            int checksum=in.readInt();
            byte[] bytes=in.readNBytes((int)size-4);
            var crc=new CRC32C();
            crc.update(bytes);
            if (bytes.length!=size-4 || in.read()!=-1 || checksum!=(int)crc.getValue())
                throw new IOException("journal checksum");
            var payload=new DataInputStream(new ByteArrayInputStream(bytes));
            var tag=NbtIo.read(payload,NbtAccounter.create(HEAP_LIMIT));
            if (payload.read()!=-1) throw new IOException("journal trailing data");
            return tag;
        }
    }

    private static long write(Path path,CompoundTag root) throws IOException {
        var buffer=new ByteArrayOutputStream();
        NbtIo.write(root,new DataOutputStream(buffer));
        if (buffer.size()>LIMIT-4) throw new IOException("journal full");
        byte[] bytes=buffer.toByteArray();
        var crc=new CRC32C();
        crc.update(bytes);
        Path dir=Files.createDirectories(path.getParent());
        Path tmp=Files.createTempFile(dir,"frontier-journal-",".tmp");
        try {
            try (var file=new FileOutputStream(tmp.toFile())) {
                var out=new DataOutputStream(file);
                out.writeInt((int)crc.getValue());
                out.write(bytes);
                file.getChannel().force(true);
            }
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            // Directory sync is not exposed on every supported filesystem.
            try (var directory=FileChannel.open(dir,StandardOpenOption.READ)) {
                directory.force(true);
            } catch (IOException | UnsupportedOperationException unsupported) {
                // Atomic replacement remains required. No guarantee against power loss.
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        return bytes.length+4L;
    }
}
