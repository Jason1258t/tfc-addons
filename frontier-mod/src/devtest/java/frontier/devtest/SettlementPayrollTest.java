package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.EasyNpcBridge;
import frontier.ResidentRoutineData;
import frontier.ResidentRoutinePolicy;
import frontier.ResidentRoutines;
import frontier.VisitorIdentity;
import frontier.SettlementPayroll;
import frontier.SettlementRoster;
import frontier.SettlementService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.SettlementPayroll.Reason.DIED;
import static frontier.SettlementPayroll.Reason.DISMISSED;
import static frontier.SettlementPayroll.Reason.LEFT_UNPAID;
import static frontier.SettlementPayroll.Status.CLOSED;
import static frontier.SettlementPayroll.Status.OPEN;

/**
 * Жалованье поселения на настоящем сервере сборки: настоящие нанятые жители, настоящий сундук-касса и настоящий тик.
 * Приспособление только переводит настоящий календарь TFC на следующий день и пополняет сундук; никаких сеттеров оплаты.
 */
@EventBusSubscriber(modid = "frontier_devtest")
public final class SettlementPayrollTest {
    private static final String[] ROLES = {"artisan", "husbandry", "winemaker", "warehouse_keeper"};
    private static final String SEED_PASS = "FRONTIER PAYROLL SEED PASS", RESTART_READY = "FRONTIER PAYROLL RESTART READY",
            RESTART_PASS = "FRONTIER PAYROLL RESTART PASS";
    /** Plain coins expected in the treasury; the named spur is a keepsake and is never taken. */
    private record Chest(long cog, long crown, long sprocket, long bevel, long spur, long bread, long keepsake) {}
    private static final Chest SEEDED = new Chest(1, 1, 3, 2, 30, 8, 1), AFTER_FIRST_DAY = new Chest(0, 1, 0, 0, 30, 8, 1),
            FINAL = new Chest(0, 1, 0, 0, 94, 8, 1), AFTER_RESTART = new Chest(1, 1, 0, 0, 94, 8, 1);
    private static final Map<String, UUID> NPC = new HashMap<>();
    private static long hireDay, restartDay;

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("frontierpayroll").requires(source -> source.hasPermission(2));
        for (String step : List.of("seed", "combined", "combinedCheck", "summary", "day1", "day2", "day3", "day4", "final", "restart", "restart2", "restart3")) {
            root.then(Commands.literal(step).executes(context -> run(context.getSource(), step)));
        }
        event.getDispatcher().register(root);
    }

    private static int run(CommandSourceStack source, String step) {
        try {
            var level = source.getLevel();
            var pos = FirstStepsTest.core(level).getBlockPos();
            var owner = owner(level);
            String result = switch (step) {
                case "seed" -> seed(level, owner, pos, false);
                case "combined" -> {
                    check(IntegratedEconomyTest.run(source,true,191)==1,"trade unlocks hiring");
                    yield seed(level,owner,pos,true);
                }
                case "combinedCheck" -> {
                    check(IntegratedEconomyTest.run(source,false,191)==1,"same exhausted trader after restart");
                    yield summary(level,pos);
                }
                case "summary" -> summary(level,pos);
                case "day1" -> day1(level);
                case "day2" -> day2(level, owner, pos);
                case "day3" -> day3(level, pos);
                case "day4" -> day4(level);
                case "final" -> lastDay(level, pos);
                default -> restart(level, owner, pos, step);
            };
            System.out.println(result);
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (Throwable failure) {
            failure.printStackTrace();
            String result = "ASSERTFAIL FRONTIER PAYROLL " + step.toUpperCase() + " FAIL: " + failure;
            System.out.println(result);
            source.sendFailure(Component.literal(result));
            return 0;
        }
    }

    private static String seed(ServerLevel level, ServerPlayer owner, BlockPos pos, boolean combined) {
        var core = FirstStepsTest.core(level);
        if (combined) {
            check(core.turnover()==200 && core.activeNpcs().size()==1,"earned threshold with live trader");
        } else {
            FirstStepsTest.verify(level, core);
            core.setActiveNpcs(List.of());
            core.setOwnerOnPlacement(owner);
            core.setTurnover(200);
            core.setSchedule(level.getGameTime()+48000,level.getGameTime()+24000);
        }
        for (BlockPos cell : BlockPos.betweenClosed(pos.offset(-12, -2, -7), pos.offset(-4, 2, 7))) {
            level.setBlock(cell, cell.getY() == pos.getY() - 2 ? Blocks.SMOOTH_STONE.defaultBlockState()
                    : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        level.setBlock(treasury(level), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        var chest = (ChestBlockEntity) level.getBlockEntity(treasury(level));
        chest.setItem(0, item("numismatics:cog", 1));
        chest.setItem(1, item("numismatics:crown", 1));
        chest.setItem(2, item("numismatics:sprocket", 3));
        chest.setItem(3, item("numismatics:bevel", 2));
        chest.setItem(4, item("numismatics:spur", 10));
        chest.setItem(5, item("numismatics:spur", 20));
        chest.setItem(6, item("minecraft:bread", 8));
        var keepsake = item("numismatics:spur", 1);
        keepsake.set(DataComponents.CUSTOM_NAME, Component.literal("keepsake"));
        chest.setItem(7, keepsake);
        chest.setChanged();
        var context = SettlementService.context(owner, pos, true);
        var land = frontier.Territory.get(level);
        if (!land.bounded(context.town().id()))
            land.found(context.town().id(),pos.offset(-16,0,-16),pos.offset(15,0,15));
        for (int i = 0; i < ROLES.length; i++) {
            BlockPos foot = pos.offset(-7, -1, -5 + 3 * i);
            var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
            level.setBlock(foot, bed.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_CLIENTS);
            level.setBlock(foot.east(), bed.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS);
            level.setBlock(pos.offset(-9, -1, -5 + 3 * i), Blocks.BARREL.defaultBlockState(), Block.UPDATE_ALL);
            SettlementService.registerHome(context, foot);
        }
        SettlementService.bindTreasury(context, treasury(level));
        freeze(level);
        for (String role : ROLES) {
            UUID vacancy = SettlementService.vacancy(context, role, bed(level, role), work(level, role)).id();
            UUID npc = SettlementService.invite(context, vacancy);
            NPC.put(role, npc);
            SettlementService.hire(context, npc);
        }
        if (combined) {
            var leisure=pos.offset(-11,-1,6);
            level.setBlock(leisure,Blocks.OAK_PLANKS.defaultBlockState(),Block.UPDATE_ALL);
            ResidentRoutines.configure(context,ResidentRoutineData.PointKind.LEISURE,leisure);
        }
        hireDay = day(level);
        check(town(level).residents().size() == 4, "four real applicants hired through the owner path");
        for (String role : ROLES) {
            var account = account(level, role);
            check(account.status() == OPEN && account.settledDay() == hireDay && account.paidTotal() == 0,
                    "hire day is settled without charge: " + role);
        }
        chest(level, SEEDED, "seeded treasury");
        return SEED_PASS;
    }

    private static String summary(ServerLevel level, BlockPos pos) {
        var town=town(level);
        check(town.residents().size()==1 && town.vacancies().size()==4 && town.homes().size()==4,"roster preserved");
        var resident=town.residents().getFirst();
        var npc=resident.npc();
        var vacancy=town.vacancy(resident.vacancy());
        check(resident.phase()==SettlementRoster.Phase.HIRED && vacancy.role().equals("artisan")
                && vacancy.bed()==bed(level,"artisan").asLong() && vacancy.work()==work(level,"artisan").asLong(),"resident anchors");
        var trader=FirstStepsTest.core(level).activeNpcs().getFirst().uuid();
        var identity=new VisitorIdentity(npc,town.owner(),level.dimension().location().toString(),pos);
        var handle=EasyNpcBridge.find(npc,level).handle();
        check(!trader.equals(npc)&&handle!=null&&EasyNpcBridge.owned(identity,level,handle),"distinct owned NPC");
        var data=ResidentRoutineData.get(level);
        var places=data.places(town.core(),town.owner());
        var obs=data.observation(npc);
        check(!data.quarantined() && places.leisure()!=null && places.leisure().pos()==pos.offset(-11,-1,6).asLong()
                && obs!=null && obs.owner().equals(town.owner()) && obs.core()==town.core()
                && obs.phase().equals(ResidentRoutinePolicy.get().phase(level.getDayTime())),"routine point and phase");
        var ledger=SettlementPayroll.get(level);
        check(ledger.account(npc).settledDay()==day(level)&&!ledger.held(town.core()),"account matches resident");
        return "FRONTIER BASELINE PASS resident="+npc+" vacancy="+vacancy.id()+" trader="+trader
                +" tick="+level.getGameTime()+" phase="+obs.phase().activity()+" state="+obs.state()
                +" day="+day(level)+" paid="+ledger.paidTotal(town.core())+" writtenOff="+ledger.writtenOff(town.core());
    }

    private static String day1(ServerLevel level) {
        check(day(level) == hireDay, "still the hire day");
        for (String role : ROLES) {
            var account = account(level, role);
            check(account.status() == OPEN && account.settledDay() == hireDay && account.paidTotal() == 0 && account.streak() == 0,
                    "hire day is never charged again: " + role);
        }
        chest(level, SEEDED, "treasury untouched on the hire day");
        nextDay(level);
        return "FRONTIER PAYROLL DAY1 PASS";
    }

    private static String day2(ServerLevel level, ServerPlayer owner, BlockPos pos) {
        check(day(level) == hireDay + 1, "second day");
        for (String role : List.of(ROLES[0], ROLES[1])) {
            var account = account(level, role);
            check(account.status() == OPEN && account.settledDay() == hireDay + 1 && account.paidTotal() == 64 && account.streak() == 0,
                    "wage paid from exact coins: " + role);
        }
        for (String role : List.of(ROLES[2], ROLES[3])) {
            var account = account(level, role);
            check(account.status() == OPEN && account.settledDay() == hireDay + 1 && account.paidTotal() == 0 && account.streak() == 1
                    && account.owed() == 64 && account.unpaidTotal() == 64, "unpaid day records debt, nothing minted: " + role);
        }
        chest(level, AFTER_FIRST_DAY, "only the cog and the sprockets/bevels were taken");
        check(SettlementPayroll.get(level).paidTotal(pos.asLong()) == 128, "town paid total");
        var handle = EasyNpcBridge.find(NPC.get(ROLES[3]), level).handle();
        LivingEntity victim = handle == null ? null : (LivingEntity) EasyNpcBridge.entity(handle);
        check(victim != null && victim.isAlive(), "keeper is a live entity");
        victim.kill();
        check(!victim.isAlive(), "actual kill of the invulnerable preset resident");
        check(SettlementService.dismiss(SettlementService.context(owner, pos, false), NPC.get(ROLES[2])), "owner dismissal confirmed");
        var winemaker = account(level, ROLES[2]);
        check(town(level).resident(winemaker.npc()) == null && winemaker.status() == CLOSED && winemaker.reason() == DISMISSED,
                "dismissed winemaker released with a closed ledger");
        return "FRONTIER PAYROLL DAY2 PASS";
    }

    private static String day3(ServerLevel level, BlockPos pos) {
        check(day(level) == hireDay + 1, "same day after the departures");
        var keeper = account(level, ROLES[3]);
        check(town(level).resident(keeper.npc()) == null && EasyNpcBridge.find(keeper.npc(), level).handle() == null
                && level.getEntity(keeper.npc()) == null && keeper.status() == CLOSED && keeper.reason() == DIED
                && keeper.paidTotal() == 0 && keeper.unpaidTotal() == 64, "killed keeper released with a closed ledger");
        chest(level, AFTER_FIRST_DAY, "departed residents are not paid");
        check(SettlementPayroll.get(level).paidTotal(pos.asLong()) == 128 && SettlementPayroll.get(level).writtenOff(pos.asLong()) == 128,
                "debts of departed residents are written off");
        nextDay(level);
        return "FRONTIER PAYROLL DAY3 PASS";
    }

    private static String day4(ServerLevel level) {
        check(day(level) == hireDay + 2, "third day");
        for (String role : List.of(ROLES[0], ROLES[1])) {
            var account = account(level, role);
            check(account.status() == OPEN && account.settledDay() == hireDay + 2 && account.streak() == 1 && account.owed() == 64
                    && account.paidTotal() == 64, "treasury value 542 >= wage but no exact coins: unpaid: " + role);
        }
        chest(level, AFTER_FIRST_DAY, "the crown is not exchanged and the wage is not overpaid");
        var chest = (ChestBlockEntity) level.getBlockEntity(treasury(level));
        chest.setItem(8, item("numismatics:cog", 2));
        chest.setItem(9, item("numismatics:spur", 64));
        chest.setChanged();
        nextDay(level);
        return "FRONTIER PAYROLL DAY4 PASS";
    }

    private static String lastDay(ServerLevel level, BlockPos pos) {
        check(day(level) == hireDay + 3, "fourth day");
        var artisan = account(level, ROLES[0]);
        check(artisan.status() == OPEN && artisan.settledDay() == hireDay + 3 && artisan.paidTotal() == 192 && artisan.streak() == 0
                && artisan.owed() == 0, "funded day pays the wage and the owed debt together");
        var husbandry = account(level, ROLES[1]);
        check(husbandry.status() == CLOSED && husbandry.reason() == LEFT_UNPAID && husbandry.unpaidTotal() == 128
                && town(level).resident(husbandry.npc()) == null && EasyNpcBridge.find(husbandry.npc(), level).handle() == null,
                "husbandry left after two unpaid days");
        chest(level, FINAL, "final treasury");
        check(SettlementPayroll.get(level).paidTotal(pos.asLong()) == 256 && SettlementPayroll.get(level).writtenOff(pos.asLong()) == 256
                && town(level).residents().size() == 1, "seed totals");
        return SEED_PASS+" final paid=256 writtenOff=256";
    }

    /** New server process: nothing is seeded again, every fact is read from the saved world first. */
    private static String restart(ServerLevel level, ServerPlayer owner, BlockPos pos, String step) {
        if (step.equals("restart")) {
            var context = SettlementService.context(owner, pos, false);
            var payroll = SettlementPayroll.get(level);
            var open = payroll.accounts(pos.asLong()).stream().filter(account -> account.status() == OPEN).toList();
            var closed = payroll.accounts(pos.asLong()).stream().filter(account -> account.status() == CLOSED).toList();
            check(open.size() == 1 && closed.size() == 3, "one hired resident and three closed accounts survived the restart");
            var artisan = open.getFirst();
            check(closed.stream().anyMatch(account -> account.reason() == DIED && account.unpaidTotal() == 64)
                    && closed.stream().anyMatch(account -> account.reason() == DISMISSED && account.unpaidTotal() == 64)
                    && closed.stream().anyMatch(account -> account.reason() == LEFT_UNPAID && account.unpaidTotal() == 128),
                    "closed reasons and written-off values persisted");
            check(town(level).resident(artisan.npc()) != null && town(level).residents().size() == 1
                    && EasyNpcBridge.find(artisan.npc(), level).handle() != null, "the same resident is still hired and loaded");
            check(!payroll.held(pos.asLong()) && payroll.paidTotal(pos.asLong()) == 256 && payroll.writtenOff(pos.asLong()) == 256,
                    "payroll is not held and the totals persisted");
            restartDay = day(level);
            check(artisan.settledDay() == restartDay && artisan.paidTotal() == 192, "same day after the restart: nothing settled again");
            chest(level, FINAL, "treasury unchanged by the restart");
            check(SettlementService.payrollStatus(context).contains("receipt checked"), "treasury receipt beside the coins was read");
            var chest = (ChestBlockEntity) level.getBlockEntity(treasury(level));
            chest.setItem(0, item("numismatics:cog", 2));
            chest.setChanged();
            nextDay(level);
            return RESTART_READY;
        }
        check(day(level) == restartDay + 1, "exactly one day passed since the restart");
        var artisan = SettlementPayroll.get(level).accounts(pos.asLong()).stream().filter(account -> account.status() == OPEN)
                .findFirst().orElseThrow();
        check(artisan.settledDay() == restartDay + 1 && artisan.paidTotal() == 256 && artisan.streak() == 0 && artisan.owed() == 0,
                "next day after the restart: exactly one debit of one wage and nothing more");
        chest(level, AFTER_RESTART, "one cog of the funded two taken once");
        check(SettlementPayroll.get(level).paidTotal(pos.asLong()) == 320, "town paid total after the restart");
        return step.equals("restart2") ? RESTART_READY : RESTART_PASS+" paid=320 writtenOff=256";
    }

    private static ServerPlayer owner(ServerLevel level) {
        var owner = FakePlayerFactory.get(level, new GameProfile(FirstStepsTest.OWNER, "FrontierTest"));
        owner.setPos(Vec3.atCenterOf(FirstStepsTest.core(level).getBlockPos().offset(0, 0, -4)));
        return owner;
    }
    private static SettlementRoster.Town town(ServerLevel level) {
        var town = SettlementRoster.get(level).town(FirstStepsTest.core(level).getBlockPos().asLong());
        check(town != null, "settlement exists");
        return town;
    }
    private static SettlementPayroll.Account account(ServerLevel level, String role) {
        var account = SettlementPayroll.get(level).account(NPC.get(role));
        check(account != null, "wage account exists: " + role);
        return account;
    }
    private static BlockPos bed(ServerLevel level, String role) { return FirstStepsTest.core(level).getBlockPos().offset(-6, -1, -5 + 3 * List.of(ROLES).indexOf(role)); }
    private static BlockPos work(ServerLevel level, String role) { return FirstStepsTest.core(level).getBlockPos().offset(-9, -1, -5 + 3 * List.of(ROLES).indexOf(role)); }
    private static BlockPos treasury(ServerLevel level) { return FirstStepsTest.core(level).getBlockPos().offset(-5, -1, 6); }
    private static ItemStack item(String id, int count) { return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)), count); }
    private static long day(ServerLevel level) { return Math.floorDiv(level.getDayTime(), 24000L); }

    private static void chest(ServerLevel level, Chest expected, String what) {
        var chest = (ChestBlockEntity) level.getBlockEntity(treasury(level));
        long cog = plain(chest, "numismatics:cog"), crown = plain(chest, "numismatics:crown"), sprocket = plain(chest, "numismatics:sprocket"),
                bevel = plain(chest, "numismatics:bevel"), spur = plain(chest, "numismatics:spur"), bread = any(chest, "minecraft:bread"), keepsake = named(chest);
        check(cog == expected.cog() && crown == expected.crown() && sprocket == expected.sprocket() && bevel == expected.bevel() && spur == expected.spur()
                && bread == expected.bread() && keepsake == expected.keepsake(), what + " but found cog " + cog + ", crown " + crown + ", sprocket " + sprocket
                + ", bevel " + bevel + ", spur " + spur + ", bread " + bread + ", named spur " + keepsake);
    }
    /** Plain coin stacks only: the same rule the payroll uses before it takes anything. */
    private static long plain(ChestBlockEntity chest, String id) {
        long count = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            var stack = chest.getItem(i);
            if (!stack.isEmpty() && stack.getComponentsPatch().isEmpty() && id.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) count += stack.getCount();
        }
        return count;
    }
    /** TFC food always carries components (heat, creation date), so non-coin items are counted by item. */
    private static long any(ChestBlockEntity chest, String id) {
        long count = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            var stack = chest.getItem(i);
            if (!stack.isEmpty() && id.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) count += stack.getCount();
        }
        return count;
    }
    private static long named(ChestBlockEntity chest) {
        long count = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            var stack = chest.getItem(i);
            if (!stack.isEmpty() && stack.has(DataComponents.CUSTOM_NAME)) count += stack.getCount();
        }
        return count;
    }

    /** The isolated server owns the real TFC calendar: it is frozen and moved by the calendar API, never by a payroll setter. */
    private static void freeze(ServerLevel level) { calendar(level, 0L); }
    private static void nextDay(ServerLevel level) {
        long untilMidnight = 24000L - Math.floorMod(level.getDayTime(), 24000L);
        calendar(level, untilMidnight + 6000L);
    }
    private static void calendar(ServerLevel level, long calendarTicks) {
        try {
            Class<?> calendars = Class.forName("net.dries007.tfc.util.calendar.Calendars");
            Object server = calendars.getField("SERVER").get(null);
            Class<?> type = server.getClass();
            type.getMethod("setCalendarTickRate", float.class).invoke(server, 0f);
            if (calendarTicks > 0) type.getMethod("skipForwardBy", long.class).invoke(server, calendarTicks);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("exact TFC calendar fixture API unavailable", error);
        }
    }
    private static void check(boolean ok, String what) { if (!ok) throw new IllegalStateException(what); }
}
