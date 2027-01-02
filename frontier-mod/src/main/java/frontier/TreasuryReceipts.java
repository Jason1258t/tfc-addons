package frontier;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

/** One attachment per chunk, potentially several settlements. Never replace a neighbour's proof. */
public final class TreasuryReceipts {
    private static final String INDEX = "ByCore";

    private TreasuryReceipts() {}

    private static CompoundTag index(@Nullable CompoundTag attachment) {
        if (attachment == null || attachment.isEmpty()) return new CompoundTag();
        if (attachment.contains(INDEX, Tag.TAG_COMPOUND)) return attachment.getCompound(INDEX);
        // #1190 stored one snapshot directly in the attachment. Promote it on the next write.
        if (!attachment.contains("Core", Tag.TAG_LONG)) throw new IllegalArgumentException("unknown payroll attachment");
        var entries = new CompoundTag();
        entries.put(Long.toString(attachment.getLong("Core")), attachment);
        return entries;
    }

    public static @Nullable CompoundTag read(@Nullable CompoundTag attachment, long core) {
        var entries = index(attachment);
        String key = Long.toString(core);
        if (!entries.contains(key)) return null;
        if (!entries.contains(key, Tag.TAG_COMPOUND)) throw new IllegalArgumentException("invalid payroll receipt");
        return entries.getCompound(key).copy();
    }

    public static CompoundTag replace(@Nullable CompoundTag attachment, long core, CompoundTag snapshot) {
        var entries = index(attachment).copy();
        String key = Long.toString(core);
        if (snapshot.isEmpty()) entries.remove(key);
        else entries.put(key, snapshot.copy());
        var result = new CompoundTag();
        result.put(INDEX, entries);
        return result;
    }
}
