package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.EasyNpcBridge;
import frontier.FactoriaCoreBlockEntity;
import frontier.Frontier;
import frontier.MarketStallBlock;
import frontier.MarketStallRegistry;
import frontier.VisitorIdentity;
import frontier.VisitorLifecycle;
import frontier.VisitorRecoveryRegistry;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Минимальный S8: активный настоящий торговец, идентичность и лавка переживают штатный рестарт. */
@EventBusSubscriber(modid = "frontier_devtest")
public final class VisitorRestartTest {
    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontiervisitor").requires(src -> src.hasPermission(2))
                .then(Commands.literal("seed").executes(c -> run(c.getSource(), true)))
                .then(Commands.literal("check").executes(c -> run(c.getSource(), false))));
    }

    private static int run(CommandSourceStack src, boolean seed) {
        String phase = seed ? "SEED" : "RESTART";
        try {
            var level = src.getLevel();
            var core = FirstStepsTest.core(level);
            check(EasyNpcBridge.availability().available(), "точные интеграции загружены");
            var player = FakePlayerFactory.get(level, new GameProfile(FirstStepsTest.OWNER, "FrontierTest"));
            player.setPos(Vec3.atCenterOf(core.getBlockPos().offset(0, 0, -4)));
            if (seed) {
                FirstStepsTest.verify(level, core);
                core.setActiveNpcs(List.of()); // заранее документированная NBT fixture, не настоящий NPC
                core.setManualTraderReadyAt(0);
                core.setSchedule(level.getGameTime() + 48000, level.getGameTime() + 24000);
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, level.getServer());
                level.setDayTime(1000);
                var result = VisitorLifecycle.manualTrader(player, level, core);
                check(result == VisitorLifecycle.ManualResult.SPAWNED, "реальный торговец: " + result);
            }
            check(core.owner().equals(FirstStepsTest.OWNER) && core.marketZone() != null && core.isFormed(), "владелец и зона сохранены");
            check(core.activeNpcs().size() == 1, "ровно один активный NPC");
            var npc = core.activeNpcs().getFirst();
            var id = new VisitorIdentity(npc.uuid(), core.owner(), level.dimension().location().toString(), core.getBlockPos());
            var intent = VisitorRecoveryRegistry.get(level).get(npc.uuid());
            var claim = MarketStallRegistry.get(level).claimForNpc(npc.uuid());
            check(intent != null && intent.id().equals(id) && !intent.retiring() && npc.stallPos().equals(intent.stall()), "журнал визита и identity");
            check(claim != null && claim.owner().equals(id.owner()) && claim.dimension().equals(id.dimension())
                    && claim.corePos().equals(id.core()) && claim.stallPos().equals(npc.stallPos())
                    && MarketStallRegistry.get(level).claimsForCore(id.core()).size() == 1, "ровно одна сохранённая системная лавка");
            check(level.getBlockState(npc.stallPos()).is(Frontier.MARKET_STALL.get())
                    && level.getBlockState(npc.stallPos()).getValue(MarketStallBlock.SYSTEM), "фактическая лавка");
            var actual = EasyNpcBridge.find(id.npc(), level);
            check(actual.ok() && actual.handle() != null && EasyNpcBridge.owned(id, level, actual.handle()), "сущность найдена, UUID/marker/измерение совпадают");
            check(npc.leaveAt() > level.getGameTime() && core.manualTraderReadyAt() > level.getGameTime(), "сроки и cooldown сохранены");
            check(VisitorLifecycle.manualTrader(player, level, core) == VisitorLifecycle.ManualResult.COOLDOWN && core.activeNpcs().size() == 1,
                    "повторный вызов не дублирует визит");
            String result = "FRONTIER VISITOR " + phase + " PASS uuid=" + id.npc() + " marker=" + id.marker() + " leaveAt=" + npc.leaveAt()
                    + " stall=" + npc.stallPos().asLong();
            System.out.println(result);
            src.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (Throwable failure) {
            String result = "ASSERTFAIL FRONTIER VISITOR " + phase + " FAIL: " + failure;
            System.out.println(result);
            src.sendFailure(Component.literal(result));
            return 0;
        }
    }

    private static void check(boolean value, String message) { if (!value) throw new IllegalStateException(message); }
}
