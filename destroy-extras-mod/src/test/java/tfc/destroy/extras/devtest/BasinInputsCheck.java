package tfc.destroy.extras.devtest;

import java.util.Arrays;

/** Перебор раскладок без загрузки Minecraft. Одна жидкость, разные компоненты и объёмы. */
public final class BasinInputsCheck {
    private record Portion(String component, int amount) {}
    private static final Portion X = new Portion("xylenes", 50);
    private static final Portion T = new Portion("toluene", 50);
    private static final Portion[] OPTIONS = {null, X, T, new Portion("premixed", 100),
        new Portion("xylenes", 49), new Portion("toluene", 51), new Portion("benzene", 50)};

    public static void main(String[] args) {
        int cases = 0, accepted = 0;
        for (int size = 0; size <= 4; size++) {
            var tanks = new Portion[size];
            for (int layout = 0; layout < Math.pow(OPTIONS.length, size); layout++) {
                int n = layout;
                for (int i = 0; i < size; i++) {
                    tanks[i] = OPTIONS[n % OPTIONS.length];
                    n /= OPTIONS.length;
                }
                var actual = BasinInputs.inspect(size, i -> tanks[i], p -> p == null, X::equals, T::equals);
                var nonempty = Arrays.stream(tanks).filter(p -> p != null).toList();
                boolean expected = nonempty.size() == 2 && nonempty.contains(X) && nonempty.contains(T);
                if (actual.separate() != expected)
                    throw new AssertionError(Arrays.toString(tanks) + " " + actual);
                if (actual.separate()) accepted++;
                cases++;
            }
        }
        if (accepted != 20) throw new AssertionError(accepted);
        System.out.println("BasinInputs PASS cases=" + cases + " accepted=" + accepted);
    }
}
