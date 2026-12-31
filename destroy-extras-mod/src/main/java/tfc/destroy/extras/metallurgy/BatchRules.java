package tfc.destroy.extras.metallurgy;

import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Выбор партии и маска списания для двух взаимозаменяемых входных слотов. */
final class BatchRules {
    private BatchRules() {}

    static <I, S> int slots(List<I> ingredients, S first, S second, BiPredicate<I, S> matches) {
        return switch (ingredients.size()) {
            case 0 -> 0;
            case 1 -> matches.test(ingredients.getFirst(), first) ? 1 :
                matches.test(ingredients.getFirst(), second) ? 2 : -1;
            case 2 -> (matches.test(ingredients.getFirst(), first) && matches.test(ingredients.getLast(), second)
                || matches.test(ingredients.getFirst(), second) && matches.test(ingredients.getLast(), first)) ? 3 : -1;
            default -> -1;
        };
    }

    static <R, K> R select(Iterable<R> recipes, K saved, int progress, Predicate<R> matches,
                           Function<R, K> id, ToIntFunction<R> priority) {
        R best = null;
        for (R candidate : recipes) {
            if (!matches.test(candidate)) continue;
            if (progress > 0 && saved != null && saved.equals(id.apply(candidate))) return candidate;
            if (best == null || priority.applyAsInt(candidate) > priority.applyAsInt(best)) best = candidate;
        }
        return best;
    }
}
