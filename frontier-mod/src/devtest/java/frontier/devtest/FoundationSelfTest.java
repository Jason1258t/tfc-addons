package frontier.devtest;

import frontier.MarketRules;
import frontier.MarketOutline;
import frontier.MarketZone;
import frontier.MarketZoneRegistry;
import frontier.ZoneError;
import frontier.ZoneRejectedException;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** Автономная проверка чистой геометрии зон, уровней и реестра без запуска Minecraft. */
public final class FoundationSelfTest {
    public static void main(String[] args) {
        testTradeLevels();
        testGeometry();
        testOutline();
        testCorners();
        testIntersections();
        testSaveLoad();
        testRegistry();
        System.out.println("FRONTIER FOUNDATION SELFTEST PASS");
    }

    private static void testTradeLevels() {
        check(MarketRules.tradeLevel(0) == 1, "уровень 1 при нуле");
        check(MarketRules.tradeLevel(49) == 1, "уровень 1 до 49");
        check(MarketRules.tradeLevel(50) == 2, "уровень 2 с 50");
        check(MarketRules.tradeLevel(199) == 2, "уровень 2 до 199");
        check(MarketRules.tradeLevel(200) == 3, "уровень 3 с 200");
        checkThrows(() -> MarketRules.tradeLevel(-1), IllegalArgumentException.class, "отрицательное число завершённых сделок");
    }

    private static void testGeometry() {
        MarketZone minimal = new MarketZone(0, 0, 0, 3, 3);
        check(minimal.width() == 4 && minimal.depth() == 4, "минимальная сторона 4");
        MarketZone maximal = new MarketZone(0, 0, 0, 23, 23);
        check(maximal.width() == 24 && maximal.depth() == 24, "максимальная сторона 24");
        checkThrows(() -> new MarketZone(0, 0, 0, 2, 3), IllegalArgumentException.class, "сторона меньше 4");
        checkThrows(() -> new MarketZone(0, 0, 0, 24, 3), IllegalArgumentException.class, "сторона больше 24");
        BlockPos core = new BlockPos(0, 0, 0);
        check(new MarketZone(0, 0, 0, 3, 0 + 3).isNear(core), "углы в пределах радиуса");
        check(!new MarketZone(21, 0, 0, 24, 3).isNear(core), "евклидов радиус важнее координатных пределов");
        check(new MarketZone(0, 24, 0, 3, 3).isNear(core), "dy=24 допустим");
        check(!new MarketZone(0, 25, 0, 3, 3).isNear(core), "dy=25 отклоняется");
    }

    private static void testOutline() {
        MarketZone zone = new MarketZone(-40, 70, 24, -35, 29);
        var boxes = MarketOutline.boxes(zone);
        check(boxes.size() == 5, "периметр и четыре угловые стойки");
        var perimeter = boxes.getFirst();
        check(perimeter.minX == -40 && perimeter.maxX == -34
                && perimeter.minZ == 24 && perimeter.maxZ == 30, "рамка покрывает обе крайние клетки пола");
        check(perimeter.minY == 71.25 && perimeter.maxY > perimeter.minY, "рамка выше пола, не вырожденная");
        var bounds = MarketOutline.bounds(zone);
        for (var box : boxes) {
            check(bounds.minX <= box.minX && bounds.maxX >= box.maxX
                    && bounds.minY <= box.minY && bounds.maxY >= box.maxY
                    && bounds.minZ <= box.minZ && bounds.maxZ >= box.maxZ, "границы culling охватывают каждую часть");
        }
        check(MarketOutline.visible(true, true, true, true), "владелец/оператор с планировщиком видит зону");
        check(!MarketOutline.visible(false, true, true, true), "сломанная форма скрывает рамку");
        check(!MarketOutline.visible(true, false, true, true), "сброс площади скрывает рамку");
        check(!MarketOutline.visible(true, true, false, true), "посторонний с планировщиком не видит рамку");
        check(!MarketOutline.visible(true, true, true, false), "владелец без планировщика не видит рамку");
    }

    private static void testCorners() {
        BlockPos core = new BlockPos(0, 10, 0);
        MarketZone zone = MarketZone.fromCorners(new BlockPos(0, 10, 0), new BlockPos(3, 10, 3), core);
        check(zone.equals(new MarketZone(0, 10, 0, 3, 3)), "углы собираются в прямоугольник");
        expectZoneError(() -> MarketZone.fromCorners(new BlockPos(0, 10, 0), new BlockPos(3, 11, 3), core),
                ZoneError.DIFFERENT_Y);
        expectZoneError(() -> MarketZone.fromCorners(new BlockPos(0, 10, 0), new BlockPos(2, 10, 3), core),
                ZoneError.SIZE);
        expectZoneError(() -> MarketZone.fromCorners(new BlockPos(20, 10, 20), new BlockPos(23, 10, 23), core),
                ZoneError.DISTANCE);
        expectZoneError(() -> MarketZone.fromCorners(new BlockPos(0, 40, 0), new BlockPos(3, 40, 3), core),
                ZoneError.DISTANCE);
        expectZoneError(() -> MarketZone.fromCorners(0, 0, 0, 3, 0, 3, 0, 25, 0), ZoneError.DISTANCE);
    }

    private static void testIntersections() {
        MarketZone first = new MarketZone(0, 0, 0, 3, 3);
        check(first.intersects(new MarketZone(3, 0, 3, 6, 6)), "общая клетка — пересечение");
        check(!first.intersects(new MarketZone(4, 0, 0, 7, 3)), "соседние без общей клетки");
        check(!first.intersects(new MarketZone(0, 1, 0, 3, 3)), "разные Y не пересекаются");
        check(!first.intersects(null), "null не пересекается");
    }

    private static void testSaveLoad() {
        MarketZone zone = new MarketZone(3, 98, -3, 8, 2);
        MarketZone loaded = MarketZone.load(zone.save());
        check(loaded.equals(zone), "NBT зоны без потерь");
        CompoundTag missing = zone.save();
        missing.remove("MaxZ");
        checkThrows(() -> MarketZone.load(missing), IllegalArgumentException.class, "неполный NBT зоны");
        CompoundTag wrong = zone.save();
        wrong.putInt("MaxX", 0);
        checkThrows(() -> MarketZone.load(wrong), IllegalArgumentException.class, "испорченный NBT зоны");
    }

    private static void testRegistry() {
        BlockPos coreA = new BlockPos(0, 100, 0);
        BlockPos coreB = new BlockPos(20, 100, 0);
        MarketZone zoneA = new MarketZone(3, 98, -3, 8, 2);
        MarketZone zoneB = new MarketZone(23, 98, -3, 28, 2);
        MarketZone overlapping = new MarketZone(3, 98, -3, 8, 2);
        MarketZoneRegistry registry = new MarketZoneRegistry();
        registry.claim(coreA, zoneA);
        check(zoneA.equals(registry.zoneAt(coreA)), "зона A занята");
        expectZoneError(() -> registry.claim(coreB, overlapping), ZoneError.OVERLAP);
        check(registry.zoneAt(coreB) == null && zoneA.equals(registry.zoneAt(coreA)), "отказ не меняет реестр");
        MarketZone zoneA2 = new MarketZone(4, 98, -2, 9, 3);
        registry.claim(coreA, zoneA2);
        check(zoneA2.equals(registry.zoneAt(coreA)), "своя зона заменяется целиком");
        registry.claim(coreB, zoneB);
        check(zoneB.equals(registry.zoneAt(coreB)), "непересекающаяся зона B занята");
        checkThrows(() -> registry.claim(coreB, new MarketZone(0, 0, 0, 3, 3)),
                ZoneRejectedException.class, "зона вдали от ядра отклоняется");

        CompoundTag saved = registry.save(new CompoundTag(), null);
        MarketZoneRegistry loaded = MarketZoneRegistry.load(saved, null);
        check(zoneA2.equals(loaded.zoneAt(coreA)) && zoneB.equals(loaded.zoneAt(coreB)), "реестр переживает сохранение");

        check(registry.release(coreA), "снятие зоны A");
        check(!registry.release(coreA), "повторное снятие безопасно");
        registry.claim(coreB, zoneB);
        registry.claim(coreA, overlapping);
        check(overlapping.equals(registry.zoneAt(coreA)), "освобождённую зону можно занять снова");

        CompoundTag corrupt = new CompoundTag();
        ListTag list = new ListTag();
        list.add(new CompoundTag());
        CompoundTag far = new CompoundTag();
        far.putLong("Core", coreA.asLong());
        far.put("Zone", new MarketZone(20, 100, 20, 23, 23).save());
        list.add(far);
        CompoundTag valid = new CompoundTag();
        valid.putLong("Core", coreA.asLong());
        valid.put("Zone", overlapping.save());
        list.add(valid);
        CompoundTag duplicate = new CompoundTag();
        duplicate.putLong("Core", coreB.asLong());
        duplicate.put("Zone", new MarketZone(4, 98, -2, 9, 3).save());
        list.add(duplicate);
        corrupt.put("Zones", list);
        MarketZoneRegistry recovered = MarketZoneRegistry.load(corrupt, null);
        check(overlapping.equals(recovered.zoneAt(coreA)) && recovered.zoneAt(coreB) == null,
                "повреждённые и пересекающиеся записи пропущены при загрузке");
    }

    private static void expectZoneError(Runnable action, ZoneError expected) {
        try {
            action.run();
        } catch (ZoneRejectedException rejected) {
            check(rejected.error() == expected, "ожидалась ошибка " + expected + ", получена " + rejected.error());
            check(rejected instanceof IllegalArgumentException, "ошибка зоны — IllegalArgumentException");
            return;
        }
        throw new IllegalStateException("ожидался отказ зоны " + expected);
    }

    private static void checkThrows(Runnable action, Class<? extends Throwable> type, String message) {
        try {
            action.run();
        } catch (Throwable thrown) {
            check(type.isInstance(thrown), message + ": неверный тип " + thrown.getClass().getName());
            return;
        }
        throw new IllegalStateException(message + ": исключение не брошено");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
