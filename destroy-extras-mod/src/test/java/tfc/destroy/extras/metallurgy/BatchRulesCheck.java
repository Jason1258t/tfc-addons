package tfc.destroy.extras.metallurgy;

import java.util.List;
import java.util.Objects;

/** Проверки правил без загрузки Minecraft. Реальные ингредиенты и слоты проверяет стенд. */
public final class BatchRulesCheck {
    private static int checks;
    private record Route(String id, int priority) {}

    private static void expect(Object actual, Object expected) {
        if (!Objects.equals(actual, expected))
            throw new AssertionError("Проверка " + (checks + 1) + ": " + actual + " вместо " + expected);
        checks++;
    }

    public static void main(String[] args) {
        var mud = List.of("mud", "lime");
        expect(BatchRules.slots(mud, "mud", "lime", String::equals), 3);
        expect(BatchRules.slots(mud, "lime", "mud", String::equals), 3);
        expect(BatchRules.slots(mud, "mud", "mud", String::equals), -1);
        expect(BatchRules.slots(List.of("mud", "mud"), "mud", "", String::equals), -1);
        expect(BatchRules.slots(List.of("iron"), "other", "iron", String::equals), 2);
        expect(BatchRules.slots(List.of("iron"), "iron", "iron", String::equals), 1);
        expect(BatchRules.slots(List.of("iron"), "other", "", String::equals), -1);
        expect(BatchRules.slots(List.<String>of(), "iron", "other", String::equals), 0);
        // Пересекающиеся теги не должны приводить к списанию двух ингредиентов из одного слота.
        expect(BatchRules.slots(List.of("ab", "a"), "a", "b", String::contains), 3);
        expect(BatchRules.slots(List.of("ab", "a"), "a", "x", String::contains), -1);

        var electro = new Route("electro", 0);
        var special = new Route("special", 1);
        for (var order : List.of(List.of(electro, special), List.of(special, electro))) {
            expect(BatchRules.select(order, electro.id(), 0, r -> true, Route::id, Route::priority), special);
            expect(BatchRules.select(order, electro.id(), 81, r -> true, Route::id, Route::priority), electro);
            expect(BatchRules.select(order, special.id(), 81, r -> r == electro, Route::id, Route::priority), electro);
            expect(BatchRules.select(order, electro.id(), 81, r -> false, Route::id, Route::priority), null);
            expect(BatchRules.select(order, null, 0, r -> r == electro, Route::id, Route::priority), electro);
        }
        var wash = new Route("wash", 0);
        var stabilize = new Route("stabilize", 0);
        for (var order : List.of(List.of(wash, stabilize), List.of(stabilize, wash)))
            expect(BatchRules.select(order, null, 0, r -> true, Route::id, Route::priority), order.getFirst());
        System.out.println("M13: " + checks + " проверок выбора рецепта и списания пройдено");
    }
}
