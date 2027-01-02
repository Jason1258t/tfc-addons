package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Disposable server simulation. Two identities, one post, one ordinary world restart. */
@EventBusSubscriber(modid="frontier_devtest")
public final class GuidePair18 {
    static final String LOG = "FRONTIER GUIDEPAIR ", KEY = "FrontierGuidePair";
    private static final UUID PROCESS = UUID.randomUUID(), NEIGHBOR = new UUID(18, 12301),
            RESERVED = new UUID(18, 12302), PUBLIC = new UUID(18, 12303), RECEIPT = new UUID(18, 12304);
    private static final String BOWL = "tfc:ceramic/bowl", SOUP = "tfc:food/vegetables_soup";
    private static RestaurantK2.Diner guest;
    private static GuideBook18 book, other;
    private static UUID cook;
    private static String result = "IDLE";
    private static boolean reload, boiled, paid;
    private static int clock;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd = Commands.literal("frontier-guidepair").requires(s -> s.hasPermission(4));
        for (String action : new String[]{"start","resume"}) cmd.then(Commands.literal(action).executes(c -> {
            if (!result.equals("IDLE")) return 0;
            level = c.getSource().getServer().overworld();
            reload = action.equals("resume");
            if (SettlementRoster.get(level).towns().isEmpty() == reload) return 0;
            result = "RUNNING";
            c.getSource().sendSuccess(() -> Component.literal(LOG + action), false);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c -> {
            c.getSource().sendSuccess(() -> Component.literal(LOG + result + " ticks=" + clock), false);
            return result.startsWith(reload ? "PASS " : "SAVED ") ? 1 : 0;
        })));
    }

    private static void denied(Runnable action) {
        try { action.run(); } catch (IllegalStateException | IllegalArgumentException expected) { return; }
        throw new AssertionError("foreign receipt or privilege accepted");
    }

    private static void calendar() throws Exception {
        var time = Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        time.getClass().getMethod("setCalendarTickRate", float.class).invoke(time, 1f);
        time.getClass().getMethod("setPlayersLoggedOn", boolean.class).invoke(time, true);
    }

    private static void verifyYard(UUID yard) {
        require(yard != null && yard.equals(YardLand.registered(level, CORE))
                && LandDevelopment.limit(context()) == 16384 && context().core().turnover() == 2
                && context().core().soldCategories().size() == 2 && SettlementService.balance(context()) == 64
                && SettlementPayroll.get(level).paidTotal(CORE.asLong()) == 64, "yard, trade or payroll changed");
    }

    private static void setup() throws Exception {
        owner = new RestaurantK2.Diner(level, new GameProfile(OWNER, "FrontierBoss"));
        guest = new RestaurantK2.Diner(level, new GameProfile(NEIGHBOR, "GuideNeighbor"));
        level.players().add(owner);
        level.players().add(guest);
        book = new GuideBook18(OWNER);
        other = new GuideBook18(NEIGHBOR);
        other.independent();
        if (!reload) {
            book.begin(owner);
            other.independent();
            require(owner.getInventory().isEmpty() && guest.getInventory().isEmpty(), "book gave rewards");
            System.out.println(LOG + "book=25 P1=one-waits,two-pass P5=wait teams=separate");
            StandCalendar.set(level, 1200);
            cook = SupperK6Test.kitchen();
            chest(TARGET).setItem(3, item(BOWL).copyWithCount(2));
            chest(KitchenK4Test.TILL).setItem(1, item(SPUR).copyWithCount(64));
        } else {
            near(CORE);
            var proof = chest(TARGET).getPersistentData().getCompound(KEY);
            require(!PROCESS.equals(proof.getUUID("Process")), "restart required");
            verifyYard(proof.getUUID("Yard"));
            book.restore(proof.getCompound("Book"));
            other.independent();
            cook = proof.getUUID("Cook");
            near(TARGET);
            var order = Supper.status(owner, RESERVED);
            require(order.sold() == 2 && order.first().equals(proof.getUUID("First"))
                    && order.second().equals(proof.getUUID("Second")), "lost order");
            guest.setPos(owner.position());
            guest.getInventory().setItem(3, item(SPUR).copyWithCount(6));
            denied(() -> Supper.collect(guest, RESERVED, 1, 6));
            require("REPLAY".equals(Supper.collect(owner, RESERVED, 1, 6))
                    && owner.getInventory().countItem(item(SOUP).getItem()) == 0
                    && chest(TARGET).countItem(item(SPUR).getItem()) == 12, "receipt replay after reload");
            System.out.println(LOG + "reload=II P7=kept personal=blocked reserved=12");
        }
        guest.setPos(owner.position());
    }

    private static void serveOwner() throws Exception {
        var store = chest(TARGET);
        var order = Supper.status(owner, RESERVED);
        require(order.prepared() == 2 && !order.first().equals(order.second()), "two distinct tickets");
        guest.getInventory().setItem(3, item(SPUR).copyWithCount(6));
        denied(() -> Supper.collect(guest, RESERVED, 1, 6));
        require(guest.getInventory().countItem(item(SPUR).getItem()) == 6, "guest debited");
        guest.getInventory().setItem(3, ItemStack.EMPTY);
        owner.getInventory().setItem(3, item(SPUR).copyWithCount(12));
        for (int portion : new int[]{1,2}) {
            require("OK".equals(Supper.collect(owner, RESERVED, portion, 6))
                    && "REPLAY".equals(Supper.collect(owner, RESERVED, portion, 6)), "owner charge");
            ((RestaurantK2.Diner)owner).eatSoup(item(SOUP).getItem(), item(BOWL).getItem());
            var receipt = portion == 1 ? order.first() : order.second();
            denied(() -> Restaurant.returnBowl(guest, RESERVED, receipt));
            require("OK".equals(Restaurant.returnBowl(owner, RESERVED, receipt)), "owner bowl");
        }
        require(store.countItem(item(SPUR).getItem()) == 12 && store.countItem(item(BOWL).getItem()) == 2,
                "pantry after meals");
        SupperK6Test.fill(true);
        for (int slot = 11; slot <= 13; slot++) require(store.getItem(slot).isEmpty(), "occupied stock slot");
        store.setItem(11, item(FOOD));
        store.setItem(12, item("tfc:food/carrot").copyWithCount(2));
        store.setItem(13, item("tfc:wood/log/oak"));
        require(KitchenReadiness.orders(owner, CORE).ready(), "not ready to cook again");
        near(CORE);
        owner.containerMenu = new FactoriaCoreMenu(12, owner.getInventory(), CORE);
        GrowthD4.build();
        StandCalendar.set(level, 1200);
        if (SettlementPayroll.get(level).paidTotal(CORE.asLong()) == 0
                && SettlementPayroll.get(level).accounts(CORE.asLong()).getFirst().settledDay() >= level.getDayTime()/24000) {
            StandCalendar.set(level, 1300);
            StandCalendar.set(level, 1200);
        }
        paid = true;
    }

    private static void grow() throws Exception {
        if (SettlementPayroll.get(level).paidTotal(CORE.asLong()) == 0) return;
        require(guest.getInventory().isEmpty(), "unexpected starting money");
        GrowthD4.trade(guest);
        require(!guest.getInventory().isEmpty(), "neighbor received no change from merchant");
        other.independent();
        guest.setPos(owner.position());
        denied(() -> YardInspection.inspect(guest, CORE));
        GrowthD4.confirm();
        var yard = YardLand.registered(level, CORE);
        verifyYard(yard);
        book.finish();
        other.independent();
        var proof = new CompoundTag();
        proof.putUUID("Process", PROCESS);
        proof.putUUID("Yard", yard);
        proof.putUUID("Cook", cook);
        proof.putUUID("First", Supper.status(owner, RESERVED).first());
        proof.putUUID("Second", Supper.status(owner, RESERVED).second());
        proof.put("Book", book.save());
        chest(TARGET).getPersistentData().put(KEY, proof);
        chest(TARGET).setChanged();
        result = "SAVED actors=2 P7=done yard=II gallery=8 trades=2 wage=64 reserve=64 meals=12 foreign=blocked";
    }

    private static void serveNeighbor() throws Exception {
        denied(() -> Restaurant.open(guest, PUBLIC));
        require(Restaurant.open(owner, PUBLIC).available() == 2, "public counter");
        require("OK".equals(Restaurant.buy(guest, PUBLIC, RECEIPT))
                && "REPLAY".equals(Restaurant.buy(guest, PUBLIC, RECEIPT)), "guest purchase");
        denied(() -> Restaurant.buy(owner, PUBLIC, RECEIPT));
        guest.eatSoup(item(SOUP).getItem(), item(BOWL).getItem());
        denied(() -> Restaurant.returnBowl(owner, PUBLIC, RECEIPT));
        require("OK".equals(Restaurant.returnBowl(guest, PUBLIC, RECEIPT))
                && "REPLAY".equals(Restaurant.returnBowl(guest, PUBLIC, RECEIPT)), "guest bowl");
        require(guest.getInventory().countItem(item(SPUR).getItem()) == 0
                && chest(TARGET).countItem(item(SPUR).getItem()) == 18
                && Restaurant.menu(guest, PUBLIC).available() == 1, "guest or till balance");
        other.independent();
        result = "PASS reload=II actors=2 P7=kept guestBook=empty guest=6 till=18 bowl=returned replay=blocked";
    }

    private static void chunks(boolean force) {
        for (int x = 100; x <= 101; x++) for (int z = 99; z <= 100; z++) level.setChunkForced(x, z, force);
    }

    private static void run() throws Exception {
        if (++clock == 1) chunks(true);
        require(clock < 4200, "timeout");
        if (clock == 90) setup();
        if (clock < 155) return;
        if (clock == 155) {
            calendar();
            if (reload) KitchenJob.local(owner, CORE, PUBLIC, cook, TARGET);
            else Supper.order(owner, CORE, RESERVED, cook, TARGET, 12);
            return;
        }
        if (paid) { grow(); return; }
        var job = KitchenJob.status(owner, reload ? PUBLIC : RESERVED);
        if (clock % 300 == 0) System.out.println(LOG + "tick=" + clock + " phase=" + job.phase() + " " + job.reason());
        require(!job.phase().equals("HELD"), "held " + job);
        if (job.phase().equals("COOK")) boiled = true;
        if (!job.phase().equals("DONE")) return;
        require(boiled, "cooking skipped");
        StandCalendar.set(level, (int)Math.floorMod(level.getDayTime(), 24000L));
        if (reload) serveNeighbor(); else serveOwner();
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable problem) {
            result = "ASSERTFAIL " + problem;
            problem.printStackTrace();
        }
        System.out.println(LOG + result + " ticks=" + clock);
        if (owner != null) level.players().remove(owner);
        if (guest != null) level.players().remove(guest);
        chunks(false);
    }
}
