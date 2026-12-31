package ee.extras.api;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Internal transport-neutral implementation used by the public game snapshot API. No world access. */
final class GameLabelRegistry<T> {
    static final int VERSION = 1;
    static final int UNAVAILABLE = -1;
    record Source<T>(String blockId, T current) {}
    private record Entry<T>(Map<String,Integer> labels, Function<T,String> read) {}
    private final Map<String,String> providers = new HashMap<>();
    private final Map<String,Entry<T>> blocks = new HashMap<>();
    private final Set<String> conflicted = new HashSet<>();
    private boolean frozen;

    private static boolean id(String s) {
        return s != null && s.length() <= 128 && s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+");
    }

    synchronized boolean register(int version, String provider, String block, Map<String,Integer> labels, Function<T,String> read) {
        if (frozen || version != VERSION || !id(provider) || !id(block) || labels == null || labels.isEmpty()
                || labels.size() > 64 || read == null) return false;
        Set<Integer> codes = new HashSet<>();
        for (var entry : labels.entrySet()) {
            if (!id(entry.getKey()) || entry.getValue() == null || entry.getValue() < 0
                    || entry.getValue() > 32767 || !codes.add(entry.getValue())) return false;
        }
        String prior = providers.putIfAbsent(provider, block);
        if (prior != null) {
            conflicted.add(prior);
            conflicted.add(block);
        }
        if (blocks.putIfAbsent(block, new Entry<>(Map.copyOf(labels), read)) != null) conflicted.add(block);
        return !conflicted.contains(block);
    }

    synchronized void freeze() { frozen = true; }
    synchronized boolean claims(String blockId) { return blocks.containsKey(blockId); }

    int readUnique(boolean allLoaded, List<Source<T>> sources) {
        Entry<T> chosen;
        T current;
        synchronized (this) {
            frozen = true; // Registration is confined to setup; no mutation once read begins.
            if (!allLoaded || sources == null) return UNAVAILABLE;
            List<Source<T>> candidates = new ArrayList<>();
            for (Source<T> source : sources) {
                if (source == null || source.blockId() == null) return UNAVAILABLE;
                if (blocks.containsKey(source.blockId())) candidates.add(source);
            }
            if (candidates.size() != 1) return UNAVAILABLE;
            Source<T> source = candidates.getFirst();
            if (conflicted.contains(source.blockId()) || source.current() == null) return UNAVAILABLE;
            chosen = blocks.get(source.blockId());
            current = source.current();
        }
        // No retained value. A provider returning unknown/null or throwing must never yield stale data.
        try {
            String key = chosen.read().apply(current);
            return key == null ? UNAVAILABLE : chosen.labels().getOrDefault(key, UNAVAILABLE);
        } catch (RuntimeException | LinkageError unavailable) {
            return UNAVAILABLE;
        }
    }
}
