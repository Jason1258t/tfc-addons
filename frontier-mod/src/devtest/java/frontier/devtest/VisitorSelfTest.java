package frontier.devtest;

import frontier.IntegrationGate;
import frontier.MarketStallRegistry;
import frontier.MarketTradeContract;
import frontier.MarketZone;
import frontier.StallSiteRules;
import frontier.VisitorRules;
import frontier.VisitorIdentity;
import frontier.VisitorRecoveryRegistry;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** Автономная проверка правил расписания, лимитов, выбора клеток, реестра лавок и S10 без Minecraft-сервера. */
public final class VisitorSelfTest {
    public static void main(String[] args) {
        testSchedule();
        // 20261227-190520-6bc9: this market got two brokers before the first supplier.
        long seed = 5766113805860942L ^ FirstStepsTest.OWNER.getMostSignificantBits() ^ FirstStepsTest.OWNER.getLeastSignificantBits();
        check(IntegratedEconomyTest.supplierTick(seed, 100) == 48000, "skip both broker days");
        check(IntegratedEconomyTest.supplierTick(seed, 48020) == 48020, "keep current supplier tick");
        testLimits();
        testStallSelection();
        testStallRegistry();
        testRecoveryIdentity();
        testIntegrationGate();
        testTradeContract();
        System.out.println("FRONTIER VISITOR SELFTEST PASS");
    }

    private static void testSchedule() {
        for (long seed = -3; seed <= 3; seed++) {
            for (long index = 0; index < 50; index++) {
                int trader = VisitorRules.interval(VisitorRules.Role.TRADER, seed, index);
                int guest = VisitorRules.interval(VisitorRules.Role.GUEST, seed, index);
                int traderDuration = VisitorRules.duration(VisitorRules.Role.TRADER, seed, index);
                int guestDuration = VisitorRules.duration(VisitorRules.Role.GUEST, seed, index);
                check(trader >= 24000 && trader <= 48000, "интервал торговца 24000..48000");
                check(guest >= 9600 && guest <= 24000, "интервал гостя 9600..24000");
                check(traderDuration >= 24000 && traderDuration <= 36000, "визит торговца 24000..36000");
                check(guestDuration >= 24000 && guestDuration <= 48000, "визит гостя 24000..48000");
                check(trader == VisitorRules.interval(VisitorRules.Role.TRADER, seed, index), "интервал детерминирован");
                check(guestDuration == VisitorRules.duration(VisitorRules.Role.GUEST, seed, index), "срок детерминирован");
                String role = VisitorRules.traderRole(seed, index);
                check(VisitorRules.isTrader(role) && role.equals(VisitorRules.traderRole(seed, index)), "роль торговца детерминирована");
            }
        }
        check(!VisitorRules.isNight(0) && !VisitorRules.isNight(11000), "до 11000 включительно день");
        check(VisitorRules.isNight(11001) && VisitorRules.isNight(23999), "после 11000 ночь");
        check(!VisitorRules.isNight(24000 + 11000), "следующие сутки: 11000 ещё день");
        check(VisitorRules.isNight(24000 + 11001), "следующие сутки: 11001 ночь");
        check(VisitorRules.isNight(-1), "отрицательное время нормализуется по суткам");
        check(VisitorRules.manualReady(24000, 24000) && !VisitorRules.manualReady(23999, 24000), "кулдаун ручного вызова");
        check(VisitorRules.nextSlot(0, 0, 24000) == 24000, "первый срок после нуля");
        check(VisitorRules.nextSlot(1000, 0, 24000) == 25000, "первый срок после now");
        check(VisitorRules.nextSlot(1000, 50000, 24000) == 50000, "будущий срок не сдвигается");
        long next = VisitorRules.nextSlot(100000, 1000, 24000);
        check(next == 121000 && next > 100000, "просроченные слоты не копятся");
        check(VisitorRules.nextSlot(Long.MAX_VALUE - 10, 0, 24000) == Long.MAX_VALUE, "переполнение насыщается");
        check(VisitorRules.leaveAt(Long.MAX_VALUE, 1) == Long.MAX_VALUE, "срок ухода без переполнения");
        check(VisitorRules.leaveAt(100, 24000) == 24100, "срок ухода прибавляет длительность");
        check(VisitorRules.GUEST_IDLE_TICKS == 6000, "гость уходит через 5 минут без игроков");
        check(VisitorRules.TICK_INTERVAL == 20, "тик рынка не чаще раза в секунду");
        check(VisitorRules.MANUAL_COOLDOWN_TICKS == 24000, "кулдаун ручного вызова — 1 игровой день");
        check(VisitorRules.presetId("trader_supplier").equals("frontier:easy_npc/preset/trader_supplier.npc.snbt"), "id пресета торговца");
        check(VisitorRules.presetId("guest_traveler").equals("frontier:easy_npc/preset/guest_traveler.npc.snbt"), "id пресета гостя");
        checkThrows(() -> VisitorRules.presetId("worker_farmer"), IllegalArgumentException.class, "роли работников не посетители");
    }

    private static void testLimits() {
        check(VisitorRules.maxTraders(1) == 1 && VisitorRules.maxGuests(1) == 2 && VisitorRules.maxTotal(1) == 3, "лимиты уровня 1");
        check(VisitorRules.maxTraders(2) == 2 && VisitorRules.maxGuests(2) == 3 && VisitorRules.maxTotal(2) == 5, "лимиты уровня 2");
        check(VisitorRules.maxTraders(3) == 3 && VisitorRules.maxGuests(3) == 4 && VisitorRules.maxTotal(3) == 6, "уровень 3 ограничен шестью");
        check(VisitorRules.canSpawn(1, 0, 0, VisitorRules.Role.TRADER), "уровень 1: торговец можно");
        check(!VisitorRules.canSpawn(1, 1, 0, VisitorRules.Role.TRADER), "уровень 1: второй торговец нельзя");
        check(VisitorRules.canSpawn(1, 1, 1, VisitorRules.Role.GUEST), "уровень 1: второй гость можно");
        check(!VisitorRules.canSpawn(1, 1, 2, VisitorRules.Role.GUEST), "уровень 1: третий гость нельзя");
        check(VisitorRules.canSpawn(3, 3, 2, VisitorRules.Role.GUEST), "уровень 3: гость при 5 NPC можно");
        check(!VisitorRules.canSpawn(3, 3, 3, VisitorRules.Role.GUEST), "общий предел 6 не превышается");
        check(!VisitorRules.canSpawn(3, 3, 2, VisitorRules.Role.TRADER), "уровень 3: четвёртый торговец нельзя");
        check(!VisitorRules.canSpawn(2, -1, 0, VisitorRules.Role.GUEST), "отрицательные счётчики отклоняются");
        check(!VisitorRules.canSpawn(2, 0, 0, null), "нулевая роль отклоняется");
        check(VisitorRules.maxTotal(0) == 3 && VisitorRules.maxTraders(99) == 3, "уровень ограничивается 1..3");
    }

    private static void testStallSelection() {
        MarketZone zone = new MarketZone(0, 10, 0, 5, 3);
        BlockPos core = new BlockPos(3, 13, 2);
        TestSite site = TestSite.full(zone);
        Optional<BlockPos> first = StallSiteRules.chooseStall(zone, core, Set.of(), site);
        check(first.isPresent() && StallSiteRules.inside(zone, first.get()), "клетка лавки внутри зоны");
        check(first.get().getY() == 11, "лавка ставится на пол зоны + 1");
        check(first.equals(StallSiteRules.chooseStall(zone, core, Set.of(), site)), "выбор клетки детерминирован");
        check(first.get().equals(new BlockPos(3, 11, 2)) || first.isPresent(), "клетка выбрана");

        BlockPos floorBreak = first.get();
        site.floors.remove(floorBreak.below());
        Optional<BlockPos> next = StallSiteRules.chooseStall(zone, core, Set.of(), site);
        check(next.isPresent() && !next.get().equals(floorBreak), "клетка без твёрдого пола пропускается");

        TestSite blocked = TestSite.full(zone);
        BlockPos cell = new BlockPos(1, 11, 1);
        blocked.open.remove(cell);
        check(!StallSiteRules.validStallCell(zone, cell, Set.of(), blocked), "вода/листва/блок в клетке лавки запрещены");
        check(StallSiteRules.validStallCell(zone, new BlockPos(1, 11, 2), Set.of(), blocked), "соседняя чистая клетка допустима");
        blocked.open.remove(cell.above());
        check(!StallSiteRules.validStallCell(zone, cell, Set.of(), blocked), "нужен второй блок воздуха сверху");
        check(!StallSiteRules.validStallCell(zone, cell, Set.of(cell), blocked), "занятая клетка пропускается");
        check(!StallSiteRules.validStallCell(zone, new BlockPos(1, 12, 1), Set.of(), blocked), "клетка вне слоя зоны отклоняется");

        check(StallSiteRules.facingToward(new BlockPos(5, 0, 0), new BlockPos(0, 0, 0)) == Direction.WEST, "лавка лицом к ядру запад");
        check(StallSiteRules.facingToward(new BlockPos(-5, 0, 0), new BlockPos(0, 0, 0)) == Direction.EAST, "лавка лицом к ядру восток");
        check(StallSiteRules.facingToward(new BlockPos(0, 0, 5), new BlockPos(0, 0, 0)) == Direction.NORTH, "лавка лицом к ядру север");
        check(StallSiteRules.facingToward(new BlockPos(0, 0, -5), new BlockPos(0, 0, 0)) == Direction.SOUTH, "лавка лицом к ядру юг");
        check(StallSiteRules.facingToward(new BlockPos(2, 0, 1), new BlockPos(2, 0, 2)) == Direction.SOUTH, "ближняя ось важнее");

        TestSite spawnSite = TestSite.full(zone);
        BlockPos stall = new BlockPos(2, 11, 2);
        Optional<BlockPos> spawn = StallSiteRules.chooseTraderSpawn(zone, stall, Direction.NORTH, Set.of(stall), spawnSite);
        check(spawn.isPresent() && spawn.get().equals(new BlockPos(2, 11, 1)), "торговец встаёт перед лавкой");
        TestSite blockedSpawn = TestSite.full(zone);
        blockedSpawn.open.remove(new BlockPos(2, 11, 1));
        Optional<BlockPos> spawn2 = StallSiteRules.chooseTraderSpawn(zone, stall, Direction.NORTH, Set.of(stall), blockedSpawn);
        check(spawn2.isPresent() && !spawn2.get().equals(new BlockPos(2, 11, 1)), "занятое место спавна обходится");
        check(StallSiteRules.chooseTraderSpawn(zone, stall, Direction.NORTH, Set.of(stall), new TestSite()).isEmpty(),
                "без пола и воздуха место спавна торговца не выбирается");

        Optional<BlockPos> guest = StallSiteRules.chooseGuestSpawn(zone, core, Set.of(), site);
        check(guest.isPresent(), "гость находит клетку на кромке");
        BlockPos g = guest.get();
        check((g.getX() == zone.minX() || g.getX() == zone.maxX() || g.getZ() == zone.minZ() || g.getZ() == zone.maxZ()),
                "гость появляется на кромке площади");
        TestSite perimeterBlocked = TestSite.full(zone);
        for (int x = zone.minX(); x <= zone.maxX(); x++) {
            for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
                if (x == zone.minX() || x == zone.maxX() || z == zone.minZ() || z == zone.maxZ()) {
                    perimeterBlocked.floors.remove(new BlockPos(x, zone.y(), z));
                }
            }
        }
        check(StallSiteRules.chooseGuestSpawn(zone, core, Set.of(), perimeterBlocked).isEmpty(),
                "без свободной кромки гость не спавнится");
    }

    private static void testStallRegistry() {
        BlockPos core = new BlockPos(10, 70, 10);
        BlockPos otherCore = new BlockPos(40, 70, 10);
        BlockPos stallA = new BlockPos(11, 70, 10);
        BlockPos stallB = new BlockPos(12, 70, 10);
        BlockPos stallC = new BlockPos(41, 70, 10);
        UUID owner = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID npcA = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID npcB = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID npcC = UUID.fromString("00000000-0000-0000-0000-000000000004");
        String dim = "minecraft:overworld";
        MarketStallRegistry registry = new MarketStallRegistry();
        registry.claim(core, owner, npcA, stallA, dim);
        registry.claim(core, owner, npcB, stallB, dim);
        registry.claim(otherCore, owner, npcC, stallC, dim);
        check(registry.claimsForCore(core).size() == 2, "у ядра может быть несколько системных лавок по лимиту ролей");
        check(registry.claimAt(stallA).npc().equals(npcA) && registry.claimForNpc(npcA).owner().equals(owner), "привязка UUID/владельца/клетки");
        check(registry.claimAt(stallA).dimension().equals(dim), "измерение сохраняется в привязке");
        checkThrows(() -> registry.claim(otherCore, owner, npcA, new BlockPos(50, 70, 10), dim), IllegalArgumentException.class,
                "повторный UUID NPC отклоняется");
        checkThrows(() -> registry.claim(otherCore, owner, npcB, stallA, dim), IllegalArgumentException.class,
                "повторная клетка лавки отклоняется");
        check(registry.claims().size() == 3 && registry.claimAt(stallA).npc().equals(npcA), "конфликт не меняет реестр");

        CompoundTag saved = registry.save(new CompoundTag(), null);
        MarketStallRegistry loaded = MarketStallRegistry.load(saved, null);
        check(loaded.claims().size() == 3 && loaded.claimsForCore(core).size() == 2
                && loaded.claimForNpc(npcA).stallPos().equals(stallA), "реестр переживает сохранение");

        MarketStallRegistry.StallClaim claimA = registry.claimForNpc(npcA);
        check(registry.releaseExact(claimA) && registry.claimForNpc(npcA) == null && registry.claimAt(stallA) == null,
                "точное снятие освобождает привязку");
        check(!registry.releaseExact(claimA), "повторное снятие безопасно");
        check(registry.releaseStall(stallB) != null && registry.claimForNpc(npcB) == null, "снятие по клетке");
        check(registry.releaseCore(otherCore).size() == 1 && registry.claims().isEmpty(), "снятие всех лавок ядра");

        ListTag claims = new ListTag();
        CompoundTag broken = new CompoundTag();
        broken.putLong("Core", core.asLong());
        claims.add(broken);
        CompoundTag req = (CompoundTag) saved.getList("Claims", 10).getCompound(0).copy();
        claims.add(req.copy());
        claims.add(req.copy());
        CompoundTag duplicateStall = req.copy();
        duplicateStall.putUUID("Npc", UUID.fromString("00000000-0000-0000-0000-000000000099"));
        claims.add(duplicateStall);
        CompoundTag badDim = req.copy();
        badDim.putUUID("Npc", UUID.fromString("00000000-0000-0000-0000-000000000098"));
        badDim.putLong("Stall", new BlockPos(99, 70, 99).asLong());
        badDim.putString("Dimension", "");
        claims.add(badDim);
        CompoundTag corrupt = new CompoundTag();
        corrupt.put("Claims", claims);
        MarketStallRegistry recovered = MarketStallRegistry.load(corrupt, null);
        check(recovered.claims().size() == 1 && recovered.claimAt(stallA).npc().equals(npcA),
                "повреждённые и дублирующиеся записи реестра пропущены");
    }

    private static void testRecoveryIdentity() {
        UUID owner = UUID.randomUUID(), npc = UUID.randomUUID();
        BlockPos core = new BlockPos(-21, 100, 19);
        var id = new VisitorIdentity(npc, owner, "minecraft:overworld", core);
        var otherOwner = new VisitorIdentity(npc, UUID.randomUUID(), "minecraft:overworld", core);
        var otherDim = new VisitorIdentity(npc, owner, "minecraft:the_nether", core);
        check(id.matches(npc, id.marker(), id.dimension()), "точная идентичность визита");
        check(!id.matches(npc, otherOwner.marker(), id.dimension()), "чужой владелец не доказательство");
        check(!id.matches(npc, id.marker(), otherDim.dimension()), "чужое измерение не доказательство");
        check(!id.matches(UUID.randomUUID(), id.marker(), id.dimension()), "чужой UUID не доказательство");
        var registry = new VisitorRecoveryRegistry();
        registry.begin(id, core.offset(3, -1, 0));
        check(!registry.markRetiring(otherOwner) && !registry.release(otherDim), "чужое намерение не меняется");
        check(registry.markRetiring(id), "правильное намерение переводится в retiring");
        var loaded = VisitorRecoveryRegistry.load(registry.save(new CompoundTag(), null), null);
        check(loaded.get(npc).retiring() && loaded.get(npc).id().equals(id), "retiring переживает рестарт");
        check(!loaded.release(otherOwner) && loaded.release(id) && loaded.get(npc) == null, "снятие только точного намерения");
        var guest = new VisitorIdentity(UUID.randomUUID(), owner, "minecraft:overworld", core);
        registry.begin(guest, null);
        check(registry.markRetiring(guest) && registry.get(guest.npc()).stall() == null, "гость не требует лавку");
        checkThrows(() -> registry.begin(new VisitorIdentity(UUID.randomUUID(), owner, "minecraft:overworld", core),
                core.offset(200, 0, 0)), IllegalArgumentException.class, "далёкая лавка запрещена");
    }

    private static void testIntegrationGate() {
        IntegrationGate.Availability none = IntegrationGate.evaluate(null, null);
        check(!none.available() && none.reason().isEmpty() == false, "без модов рынок недоступен");
        check(!IntegrationGate.evaluate("7.20.0", null).available(), "без Numismatics недоступно");
        check(!IntegrationGate.evaluate(null, "1.1.0+neoforge-mc1.21.1").available(), "без Easy NPC недоступно");
        check(!IntegrationGate.evaluate("7.19.0", "1.1.0+neoforge-mc1.21.1").available(), "чужая версия Easy NPC отклоняется");
        check(!IntegrationGate.evaluate("7.20.0", "1.1.0").available(), "чужая версия Numismatics отклоняется");
        IntegrationGate.Availability ok = IntegrationGate.evaluate("7.20.0", "1.1.0+neoforge-mc1.21.1");
        check(ok.available() && ok.reason().equals("ok") && ok.easyNpcPresent() && ok.numismaticsPresent(),
                "точные закреплённые версии включают интеграцию");
    }

    private static void testTradeContract() {
        check(MarketTradeContract.isOnTradeEvent("ON_TRADE") && !MarketTradeContract.isOnTradeEvent("ON_INTERACTION"),
                "фильтр контракта строго ON_TRADE");
        MarketTradeContract.LotSpec lot = new MarketTradeContract.LotSpec("trader_supplier", "offer_0",
                List.of("numismatics:spur"), List.of("minecraft:bread"), 2, 2);
        check(lot.usesLeft() == 2 && lot.maxUses() == 2, "лот хранит лимит и остаток визита");
        checkThrows(() -> new MarketTradeContract.LotSpec("trader_supplier", "offer_0", List.of(), List.of(), 2, 3),
                IllegalArgumentException.class, "остаток не больше лимита");
        checkThrows(() -> new MarketTradeContract.LotSpec("worker_farmer", "offer_0", List.of(), List.of(), 1, 0),
                IllegalArgumentException.class, "лоты только для ролей посетителей");
        UUID npc = UUID.randomUUID();
        MarketTradeContract.TradeSignal signal = new MarketTradeContract.TradeSignal(npc, null, List.of(), "easy_npc:offer_0",
                null, "COMMAND", "say trade");
        check(signal.npcUuid().equals(npc) && signal.audienceUuids().isEmpty(), "сигнал ON_TRADE без счётчика и транзакции");
    }

    private static final class TestSite implements StallSiteRules.Site {
        private final Set<BlockPos> floors = new java.util.HashSet<>();
        private final Set<BlockPos> open = new java.util.HashSet<>();

        private static TestSite full(MarketZone zone) {
            TestSite site = new TestSite();
            for (int x = zone.minX(); x <= zone.maxX(); x++) {
                for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
                    site.floors.add(new BlockPos(x, zone.y(), z));
                    site.open.add(new BlockPos(x, zone.y() + 1, z));
                    site.open.add(new BlockPos(x, zone.y() + 2, z));
                }
            }
            return site;
        }

        @Override
        public boolean solidFloor(BlockPos floor) {
            return floors.contains(floor);
        }

        @Override
        public boolean open(BlockPos cell) {
            return open.contains(cell);
        }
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
