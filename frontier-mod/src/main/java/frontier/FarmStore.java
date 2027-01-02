package frontier;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.function.ToIntFunction;
import java.util.zip.CRC32C;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import static frontier.FarmMarket.*;

/**
 * Each farm has a forced journal and one private inventory reconstructed from it.
 * The latest order ID is saved alongside each external inventory. Never repeat an
 * interrupted transfer even if the loaded chunk appears to contain the old input.
 */
final class FarmStore {
    record Port(Container container, CompoundTag data, Runnable dirty) {
        void stamp(String key, UUID id) {
            data.putUUID(key, id);
            dirty.run();
        }
        void check(String key, UUID expected) {
            if (expected == null ? data.contains(key) : !data.hasUUID(key) || !expected.equals(data.getUUID(key)))
                throw new IllegalStateException("mismatched farm endpoint");
        }
    }

    record Environment(UUID town, BlockPos work, Port source, BlockPos treasury, Port municipal,
                       UUID actor, Port player, long period, int rate, FarmAccess.Terms terms) {}

    private static final String WORK = "FrontierFarmWork";
    private static final String PROPRIETOR = "FrontierFarmOwner";
    private static final int CAP = 512, BYTES = 8 << 20;
    private final Path file;
    private final HolderLookup.Provider lookup;
    private final ToIntFunction<ItemStack> denomination;
    private final String marker;
    private final FarmBook book;
    private final CompoundTag root;
    private final ListTag history;
    private final boolean exists;
    private BlockPos taxChest;
    private final Map<UUID,Long> lotDates=new HashMap<>(); // Original STOCK date, never taken from a transport or a client.

    FarmStore(Path file, String dimension, UUID owner, HolderLookup.Provider lookup,
              ToIntFunction<ItemStack> denomination) {
        this.file = file;
        this.lookup = lookup;
        this.denomination = denomination;
        marker = "FrontierFarm_"+owner;
        book = new FarmBook(owner, denomination);
        exists = !Files.notExists(file, LinkOption.NOFOLLOW_LINKS);
        if (!exists) {
            root = new CompoundTag();
            root.putInt("Version", 1);
            root.putString("Dimension", dimension);
            root.putUUID("Owner", owner);
            root.putBoolean("Due", false);
            history = new ListTag();
            root.put("History", history);
            return;
        }
        try {
            root = read(file);
            if (!root.contains("Version",Tag.TAG_INT) || root.getInt("Version") != 1
                    || !dimension.equals(root.getString("Dimension")) || !owner.equals(root.getUUID("Owner"))
                    || !root.hasUUID("Town") || !root.contains("Work",Tag.TAG_LONG)
                    || !root.contains("Pending",Tag.TAG_BYTE) || root.getBoolean("Pending")
                    || !root.contains("Due",Tag.TAG_BYTE)) throw new IOException("invalid or pending farm");
            history = SettlementData.rows(root,"History",CAP);
            if (history.isEmpty()) throw new IOException("empty farm history");
            for (Tag item : history) restore((CompoundTag)item);
            var inventory=SettlementData.rows(root,"Inventory",29).copy();
            for (var item:inventory) {
                var slot=(CompoundTag)item;
                int index=slot.getInt("Slot");
                if (index==0 || index>=27) decay(slot,"Stack",lotDates.getOrDefault(book.lotAt(index),CourierFood.NONE));
            }
            if (!book.snapshot(lookup).equals(inventory))
                throw new IOException("farm inventory and journal disagree");
            book.due = root.getBoolean("Due");
            if (book.due && book.tax().spur() == 0) throw new IOException("invalid due");
        } catch (IOException | RuntimeException error) {
            throw new IllegalStateException("unverified farm "+owner,error);
        }
    }

    boolean exists() { return exists; }
    BlockPos work() { return BlockPos.of(root.getLong("Work")); }
    private UUID last() { return history.isEmpty() ? null : history.getCompound(history.size()-1).getUUID("Id"); }

    List<View> rows(Port source) {
        var active=views(source);
        return active.isEmpty()?List.of(book.view()):active;
    }

    List<View> views(Port source) {
        source.check(PROPRIETOR, book.owner);
        source.check(WORK, last());
        return book.views();
    }

    View view(Port source) {
        source.check(PROPRIETOR, book.owner);
        source.check(WORK, last());
        return book.view();
    }

    // After leaving the stall the carrier may finish its return without the seller or chest being loaded.
    // The disk journal and the wallet must agree on both the reservation and its exact disposition.
    Receipt checkKitchen(UUID town, BlockPos pos, UUID actor, Port wallet, Request reservation, Request disposition,
                         boolean carrying) {
        if (!exists || !work().equals(pos) || !town.equals(root.getUUID("Town")))
            throw new IllegalStateException("Сверьте прилавок фермера");
        wallet.check(marker,book.lastPlayer.get(actor));
        var receipt=book.replay(reservation,actor);
        if (receipt==null) throw new IllegalStateException("Нет квитанции брони");
        for (var item:history) {
            var row=(CompoundTag)item;
            if (!row.hasUUID("Link") || !reservation.id().equals(row.getUUID("Link"))) continue;
            var q=book.journal.get(row.getUUID("Id")).request();
            if (q.action()!=Action.BUY && q.action()!=Action.CANCEL) continue;
            if (!q.equals(disposition)) throw new IllegalStateException("Иной расчёт по брони");
            if (carrying) {
                // All spur leave the purse. BUY fills its first slot with the whole lot.
                var cargo=wallet.container().getItem(0);
                var current=cargo.saveOptional(lookup);
                var expected=SettlementData.rows(row,"Delta",36).getCompound(0).getCompound("After");
                if (q.action()!=Action.BUY || expected.isEmpty() || !(expected.equals(current)
                        || CourierFood.sameAfterDecay(expected,current)
                        && CourierFood.inspect(cargo,CourierFood.date(expected))==CourierFood.State.SPOILED))
                    throw new IllegalStateException("Груз не совпал с накладной фермера");
            }
            return book.replay(q,actor);
        }
        if (disposition!=null) throw new IllegalStateException("Нет квитанции расчёта");
        return receipt;
    }

    private static int slots(Request q) { return q.playerAction() ? 36 : 27; }

    private CompoundTag event(Request q, UUID actor, long period, int rate, FarmAccess.Terms terms,
                              BlockPos treasury, Receipt receipt, ListTag changes) {
        var tag = new CompoundTag();
        tag.putUUID("Id", q.id());
        if (actor != null) tag.putUUID("Player", actor);
        tag.putString("Action", q.action().name());
        if (q.link() != null) tag.putUUID("Link", q.link());
        tag.putInt("Count", q.count());
        tag.putLong("Price", q.unitSpur());
        tag.putInt("Slot", q.slot());
        tag.putLong("Current", period);
        tag.putInt("Rate", rate);
        if (terms != null) {
            tag.putInt("Personal", terms.personal());
            tag.putInt("Promised", terms.promised());
            tag.putInt("Limit", terms.limit());
            tag.putLong("Unit", terms.unitSpur());
        }
        if (q.action() == Action.CLOSE && receipt.spur() > 0) tag.putLong("Treasury", treasury.asLong());
        tag.putLong("Period", receipt.period());
        tag.putLong("Spur", receipt.spur());
        tag.putInt("Units", receipt.count());
        tag.putInt("Carry", receipt.carryBps());
        tag.putLong("Balance", book.inventory.balance(FarmInventory.WALLET));
        tag.put("Delta", changes);
        return tag;
    }

    // TFC 4.2.9 sanitizes an expired creation_date on encode. Replay against a detached
    // comparison image, keeping the original dated event (including player receipts) untouched.
    private void decay(CompoundTag slot,String key,long original) {
        var image=slot.getCompound(key);
        long date=CourierFood.date(image);
        if (date<0 || !Set.of("tfc:food/carrot","tfc:food/cabbage").contains(image.getString("id"))) return;
        if (date!=original) throw new IllegalStateException("mismatched farm lot date");
        var stack=ItemStack.parse(lookup,image.copy()).orElseThrow();
        var current=stack.save(lookup);
        if (current.equals(image)) return;
        if (!CourierFood.sameAfterDecay(image,current) || CourierFood.inspect(stack,date)!=CourierFood.State.SPOILED)
            throw new IllegalStateException("unverified farm decay");
        slot.put(key,current);
    }

    private ListTag replayImages(Request q,ListTag changes) {
        if (q.action()!=Action.STOCK && q.action()!=Action.BUY) return changes;
        var copy=changes.copy();
        for (var item:copy) {
            var delta=(CompoundTag)item;
            long before=CourierFood.date(delta.get("Before"));
            if (q.action()==Action.STOCK && delta.getInt("Slot")==0) lotDates.put(q.id(),before);
            decay(delta,"Before",before);
            // A merge keeps the buyer's previous stack date. Empty or vacated slots take the lot date.
            if (q.action()==Action.BUY) decay(delta,"After",before>=0?before:lotDates.getOrDefault(book.saleLot(q.link()),CourierFood.NONE));
        }
        return copy;
    }

    private void restore(CompoundTag row) {
        var q = new Request(row.getUUID("Id"),book.owner,Action.valueOf(row.getString("Action")),
                row.hasUUID("Link") ? row.getUUID("Link") : null,
                row.getInt("Count"), row.getLong("Price"), row.getInt("Slot"));
        var actor = row.hasUUID("Player") ? row.getUUID("Player") : null;
        var terms = row.contains("Unit") ? new FarmAccess.Terms(row.getInt("Personal"),row.getInt("Promised"),
                row.getInt("Limit"),row.getLong("Unit")) : null;
        var changes = SettlementData.rows(row,"Delta",slots(q));
        var replay=replayImages(q,changes);
        var external = FarmInventory.before(slots(q), replay, lookup, denomination);
        var receipt = book.advance(q, actor, row.getLong("Current"), row.getInt("Rate"), terms, external);
        if (q.action()==Action.CLOSE && receipt.spur()>0) {
            var pos = BlockPos.of(SettlementData.number(row,"Treasury"));
            if (pos.equals(work()) || taxChest!=null && !pos.equals(taxChest)) throw new IllegalStateException("wrong treasury");
            taxChest = pos;
        }
        external.verify(replay, lookup);
        if (!row.equals(event(q,actor,row.getLong("Current"),row.getInt("Rate"),terms,taxChest,receipt,changes)))
            throw new IllegalStateException("farm receipt mismatch");
    }

    Result execute(Environment env, Request q) {
        if (!q.farmer().equals(book.owner) || (env.player()!=null) != q.playerAction()
                || env.work().equals(env.treasury()) || env.source()==null) throw fail("DENIED");
        if (env.player()!=null && env.player().container()==env.source().container()
                || env.municipal()!=null && (env.municipal().container()==env.source().container()
                || env.player()!=null && env.municipal().container()==env.player().container())) throw fail("DENIED");
        if (exists && (!env.town().equals(root.getUUID("Town")) || !env.work().equals(work())))
            throw fail("DENIED");
        env.source().check(PROPRIETOR,book.owner);
        env.source().check(WORK,last());
        if (env.player()!=null) env.player().check(marker,book.lastPlayer.get(env.actor()));
        if (taxChest!=null) {
            if (!taxChest.equals(env.treasury()) || env.municipal()==null) throw fail("HELD");
            env.municipal().check(marker,book.lastTax);
        } else if (env.municipal()!=null) env.municipal().check(marker,null);
        var replay = book.replay(q,env.actor());
        if (replay != null) return new Result("REPLAY", replay);
        if (history.size() >= CAP || history.size() >= CAP-2 && q.action()!=Action.CLOSE && q.action()!=Action.FUND)
            throw fail("HELD");
        var endpoint = switch(q.action()) {
            case STOCK, RECALL, FUND -> env.source();
            case CLOSE -> env.municipal();
            default -> env.player();
        };
        var external = endpoint==null ? new FarmInventory(slots(q),denomination)
                : FarmInventory.copy(endpoint.container(),slots(q),denomination);
        Receipt receipt;
        try {
            if (q.action()==Action.CLOSE && endpoint==null && book.tax().spur()>0) {
                book.closing(q,env.period());
                return due();
            }
            receipt = book.advance(q,env.actor(),env.period(),env.rate(),env.terms(),external);
        } catch (Refusal rejected) {
            if (q.action()==Action.CLOSE && Set.of("NO_SPACE","NO_CHANGE").contains(rejected.getMessage()))
                return due();
            throw rejected;
        }
        var changes = endpoint==null ? new ListTag() : external.changes(endpoint.container(),lookup);
        // Verify that the exact on-disk input describes the actual stacks before writing an intent.
        for (Tag item : changes) {
            FarmInventory.parse((CompoundTag)item,"Before",lookup);
            FarmInventory.parse((CompoundTag)item,"After",lookup);
        }
        history.add(event(q,env.actor(),env.period(),env.rate(),env.terms(),env.treasury(),receipt,changes));
        root.putUUID("Town",env.town());
        root.putLong("Work",env.work().asLong());
        root.putBoolean("Due",book.due);
        root.put("Inventory",book.snapshot(lookup));
        checkpoint(true);
        if (!changes.isEmpty()) {
            external.apply(endpoint.container(),changes,lookup);
            if (endpoint!=env.source()) endpoint.stamp(marker,q.id());
        }
        env.source().stamp(WORK,q.id());
        checkpoint(false);
        return new Result("OK",receipt);
    }

    private Result due() {
        if (!book.due) {
            root.putBoolean("Due",true);
            checkpoint(false);
        }
        return new Result("DUE",book.pending());
    }

    private void checkpoint(boolean pending) {
        root.putBoolean("Pending",pending);
        try {
            write(file,root);
        } catch (IOException failed) {
            throw new IllegalStateException("farm journal IO",failed);
        }
    }

    private static CompoundTag read(Path path) throws IOException {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>BYTES)
            throw new IOException("farm journal length");
        try (var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            int checksum=in.readInt();
            byte[] data=in.readNBytes(BYTES);
            var crc=new CRC32C();
            crc.update(data);
            if (checksum!=(int)crc.getValue() || in.read()!=-1) throw new IOException("farm checksum");
            var payload=new DataInputStream(new ByteArrayInputStream(data));
            var tag=NbtIo.read(payload,NbtAccounter.create(64L<<20));
            if (payload.read()!=-1) throw new IOException("farm trailing data");
            return tag;
        }
    }

    private static void write(Path file,CompoundTag tag) throws IOException {
        var buffer = new ByteArrayOutputStream();
        NbtIo.write(tag,new DataOutputStream(buffer));
        if (buffer.size()>BYTES-4) throw new IOException("farm journal capacity");
        var crc=new CRC32C();
        crc.update(buffer.toByteArray());
        var directory=Files.createDirectories(file.getParent());
        var tmp=Files.createTempFile(directory,"farm-",".tmp");
        try {
            try (var stream=new FileOutputStream(tmp.toFile())) {
                var out=new DataOutputStream(stream);
                out.writeInt((int)crc.getValue());
                buffer.writeTo(out);
                stream.getChannel().force(true);
            }
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            try (var dir=FileChannel.open(directory,StandardOpenOption.READ)) {
                dir.force(true);
            } catch (UnsupportedOperationException ignored) {
                // Some platforms do not support forcing directories.
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
