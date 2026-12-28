package frontier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.LoggerFactory;

/** Common disk boundary for the three dimension-local settlement files. */
abstract class SettlementData extends SavedData {
    static final int SCHEMA = 1;
    private CompoundTag original;
    SettlementJournal journal;
    long generation;

    final void changed() {
        setDirty();
        if (journal != null) journal.changed();
    }

    final void generation(CompoundTag root) {
        if (root.contains("Generation")) {
            generation = number(root, "Generation");
            if (generation <= 0) throw new IllegalArgumentException("invalid settlement generation");
        }
    }

    // DimensionDataStorage.get also returns null after an I/O/decompression error.
    // Only a positively absent path permits a new registry.
    static <T extends SettlementData> T get(ServerLevel level, String name, Supplier<T> create,
            BiFunction<CompoundTag, HolderLookup.Provider, T> decode) {
        var storage = level.getDataStorage();
        var factory = new Factory<>(create, (tag, lookup) -> {
            T value = decode.apply(tag, lookup);
            if (!value.quarantined() && !tag.contains("Schema")) {
                Path file = path(level, name);
                try {
                    Path backup = file.resolveSibling(name + ".v0-" + UUID.randomUUID() + ".bak");
                    Files.copy(file, backup);
                    if (Files.mismatch(file, backup) != -1) throw new IOException("backup differs");
                    value.setDirty();
                } catch (IOException | SecurityException failure) {
                    value.quarantine(tag, failure);
                }
            }
            return value;
        });
        T data = storage.get(factory, name);
        if (data == null) {
            Path file = path(level, name);
            data = create.get();
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS))
                data.quarantine(new CompoundTag(), new IOException("Cannot read " + file));
            storage.set(name, data);
        }
        return data;
    }

    static Path path(ServerLevel level, String name) {
        return DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT))
                .resolve("data").resolve(name + ".dat");
    }

    static void checkSchema(CompoundTag root) {
        if (root.contains("Schema") && (!root.contains("Schema", Tag.TAG_INT) || root.getInt("Schema") != SCHEMA))
            throw new IllegalArgumentException("unsupported settlement schema");
    }

    static void header(CompoundTag root) {
        checkSchema(root);
        if (!root.contains("Quarantined", Tag.TAG_BYTE) || root.getBoolean("Quarantined"))
            throw new IllegalArgumentException("invalid or quarantined settlement data");
    }

    static ListTag rows(CompoundTag root, String key, int limit) {
        if (!(root.get(key) instanceof ListTag list) || list.size() > limit
                || (!list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("invalid or oversized " + key);
        return list;
    }

    static long number(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new IllegalArgumentException("invalid " + key);
        return tag.getLong(key);
    }

    final void quarantine(CompoundTag tag, Exception cause) {
        original = tag.copy();
        setDirty(false);
        LoggerFactory.getLogger("frontier").warn("{} locked: {}", getClass().getSimpleName(), cause.toString());
    }

    public final boolean quarantined() { return original != null; }
    @Override public final boolean isDirty() { return !quarantined() && super.isDirty(); }

    final void mutable() {
        if (quarantined()) throw new IllegalStateException("settlement data quarantined");
    }

    @Override public final CompoundTag save(CompoundTag root, HolderLookup.Provider lookup) {
        if (quarantined()) return original.copy();
        root.putInt("Schema", SCHEMA);
        root.putBoolean("Quarantined", false);
        if (generation != 0) root.putLong("Generation", generation);
        return encode(root);
    }

    abstract CompoundTag encode(CompoundTag root);
}
