package tfc.destroy.extras.devtest;

import java.util.function.IntFunction;
import java.util.function.Predicate;

/** Число доступных баков зависит от сборки. Обе точные порции должны занимать разные баки. */
record BasinInputs(int tanks, int occupied, int xSlot, int tSlot) {
    static <T> BasinInputs inspect(int tanks, IntFunction<T> read, Predicate<T> empty,
            Predicate<T> xylenes, Predicate<T> toluene) {
        int occupied = 0, x = -1, t = -1;
        for (int i = 0; i < tanks; i++) {
            T stack = read.apply(i);
            if (empty.test(stack)) continue;
            occupied++;
            if (xylenes.test(stack)) x = i;
            if (toluene.test(stack)) t = i;
        }
        return new BasinInputs(tanks, occupied, x, t);
    }

    boolean separate() {
        return occupied == 2 && xSlot >= 0 && tSlot >= 0 && xSlot != tSlot;
    }
}
