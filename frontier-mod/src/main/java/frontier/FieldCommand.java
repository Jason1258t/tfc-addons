package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class FieldCommand {
    private FieldCommand() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var farmer = Commands.argument("farmer", UuidArgument.uuid());
        farmer.then(Commands.literal("status").executes(c -> run(c, "status")));
        for (var mode : new String[]{"adopt", "adopt-market"})
            farmer.then(Commands.literal(mode).then(Commands.argument("order", UuidArgument.uuid())
                    .executes(c -> run(c, mode))));
        for (var mode : new String[]{"inspect", "stop"})
            farmer.then(Commands.literal(mode).executes(c -> irrigation(c, mode, false)));
        var forecast=Commands.literal("forecast");
        for (var crop:FieldCrop.values())
            forecast.then(Commands.literal(crop.id).executes(c -> irrigation(c,crop.id,false)));
        farmer.then(forecast);
        for (var mode : new String[]{"preview", "prepare"}) {
            var max = Commands.argument("max", IntegerArgumentType.integer(0,100))
                    .executes(c -> irrigation(c, mode, false))
                    .then(Commands.argument("outlet", BlockPosArgument.blockPos()).executes(c -> irrigation(c, mode, true)));
            farmer.then(Commands.literal(mode).then(Commands.argument("soil", BlockPosArgument.blockPos())
                    .then(Commands.argument("end", BlockPosArgument.blockPos())
                    .then(Commands.argument("min", IntegerArgumentType.integer(0,100)).then(max)))));
        }
        for (var mode : new String[]{"assign", "market"})
            farmer.then(Commands.literal(mode).then(Commands.argument("soil", BlockPosArgument.blockPos())
                    .then(Commands.argument("order", UuidArgument.uuid()).executes(c -> run(c, mode)))));
        for (var mode : new String[]{"plan", "plan-market"}) {
            var cycles = Commands.argument("cycles", IntegerArgumentType.integer(1, FarmPlan.MAX_CYCLES))
                    .then(Commands.argument("order", UuidArgument.uuid()).executes(c -> run(c, mode)));
            farmer.then(Commands.literal(mode).then(Commands.argument("soil", BlockPosArgument.blockPos())
                    .then(Commands.argument("end", BlockPosArgument.blockPos()).then(cycles))));
        }
        event.getDispatcher().register(Commands.literal("frontier-field")
                .then(Commands.argument("core", BlockPosArgument.blockPos()).then(farmer)));
    }

    private static int irrigation(CommandContext<CommandSourceStack> c, String mode, boolean water) throws CommandSyntaxException {
        var source = c.getSource();
        var owner = source.getPlayerOrException();
        var core = BlockPosArgument.getBlockPos(c,"core");
        var farmer = UuidArgument.getUuid(c,"farmer");
        try {
            var text = switch (mode) {
                case "cabbage","carrot","barley","tomato","pumpkin" -> Earthworks.forecast(owner,core,farmer,
                        FieldCrop.valueOf(mode.toUpperCase(java.util.Locale.ROOT)));
                case "inspect","stop" -> Earthworks.status(owner,core,farmer,mode.equals("stop"));
                default -> Earthworks.plan(owner,core,farmer,BlockPosArgument.getBlockPos(c,"soil"),
                        BlockPosArgument.getBlockPos(c,"end"),IntegerArgumentType.getInteger(c,"min"),
                        IntegerArgumentType.getInteger(c,"max"),water?BlockPosArgument.getBlockPos(c,"outlet"):null,
                        mode.equals("prepare"));
            };
            source.sendSuccess(() -> Component.literal(text),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException denied) {
            source.sendFailure(Component.literal("Поле недоступно. "+denied.getMessage()));
            return 0;
        }
    }

    private static int run(CommandContext<CommandSourceStack> c, String mode) throws CommandSyntaxException {
        var source = c.getSource();
        var owner = source.getPlayerOrException();
        var farmer = UuidArgument.getUuid(c, "farmer");
        var core = BlockPosArgument.getBlockPos(c, "core");
        try {
            FieldWork.PlanView plan;
            if (mode.equals("status")) {
                var town = SettlementService.context(owner, core, true).town();
                if (!owner.getUUID().equals(town.owner()) || town.independent(farmer) == null)
                    throw new IllegalArgumentException("Нет доступа к участку");
                plan = FieldWork.planView(owner.serverLevel(), farmer);
                if (plan == null) throw new IllegalArgumentException("Нет назначенного участка");
            } else if (mode.startsWith("adopt")) {
                plan = FieldWork.adoptSowing(owner, core, farmer, UuidArgument.getUuid(c, "order"), mode.endsWith("market"));
            } else {
                var soil = BlockPosArgument.getBlockPos(c, "soil");
                var order = UuidArgument.getUuid(c, "order");
                boolean grouped = mode.startsWith("plan");
                var end = grouped ? BlockPosArgument.getBlockPos(c, "end") : soil;
                var plots = FarmPlan.rectangle(soil, end);
                plan = FieldWork.plan(owner, core, farmer, plots,
                        grouped ? IntegerArgumentType.getInteger(c, "cycles") : 1, mode.endsWith("market"), order);
            }
            var skipped = plan.plots().stream().filter(v -> "SKIPPED".equals(v.phase())).count();
            source.sendSuccess(() -> Component.literal("Собрано " + plan.completed() + " из "
                    + plan.plots().size() * plan.cycles() + " урожаев · пропущено " + skipped + " · " + plan.order()), false);
            for (var v : plan.plots())
                source.sendSuccess(() -> Component.literal("Грядка " + v.soil().toShortString() + " · " + v.phase()
                        + " / " + v.status() + " · " + v.crop() + " · влажность " + v.hydration()
                        + " · " + v.temperature() + " °C · стадия " + v.age()), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException denied) {
            source.sendFailure(Component.literal("Поле недоступно. " + denied.getMessage()));
            return 0;
        }
    }
}
