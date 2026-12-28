package frontier;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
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
        for (var mode : new String[]{"assign", "market"})
            farmer.then(Commands.literal(mode).then(Commands.argument("soil", BlockPosArgument.blockPos())
                    .then(Commands.argument("order", UuidArgument.uuid()).executes(c -> run(c, mode)))));
        event.getDispatcher().register(Commands.literal("frontier-field")
                .then(Commands.argument("core", BlockPosArgument.blockPos()).then(farmer)));
    }

    private static int run(CommandContext<CommandSourceStack> c, String mode) throws CommandSyntaxException {
        var source = c.getSource();
        var owner = source.getPlayerOrException();
        var farmer = UuidArgument.getUuid(c, "farmer");
        var core = BlockPosArgument.getBlockPos(c, "core");
        try {
            FieldWork.View v;
            if (mode.equals("status")) {
                var town = SettlementService.context(owner, core, true).town();
                if (!owner.getUUID().equals(town.owner()) || town.independent(farmer) == null)
                    throw new IllegalArgumentException("Нет доступа к участку");
                v = FieldWork.view(owner.serverLevel(), farmer);
                if (v == null) throw new IllegalArgumentException("Нет назначенного участка");
            } else {
                var soil = BlockPosArgument.getBlockPos(c, "soil");
                var order = UuidArgument.getUuid(c, "order");
                v = mode.equals("market") ? FieldWork.assignForMarket(owner, core, farmer, soil, order)
                        : FieldWork.assign(owner, core, farmer, soil, order);
            }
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
