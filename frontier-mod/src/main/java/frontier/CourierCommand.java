package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class CourierCommand {
    private CourierCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-courier")
                .then(Commands.literal("status").then(Commands.argument("order", UuidArgument.uuid())
                        .executes(c -> run(c, "status"))))
                .then(Commands.literal("cancel").then(Commands.argument("order", UuidArgument.uuid())
                        .executes(c -> run(c, "cancel"))))
                .then(Commands.literal("send")
                        .then(Commands.argument("core", BlockPosArgument.blockPos())
                        .then(Commands.argument("order", UuidArgument.uuid())
                        .then(Commands.argument("worker", UuidArgument.uuid())
                        .then(Commands.argument("receiver", BlockPosArgument.blockPos())
                        .then(Commands.argument("count", IntegerArgumentType.integer(1,99))
                        .executes(c -> run(c, "send"))
                        .then(Commands.argument("horse", UuidArgument.uuid())
                        .then(Commands.argument("cart", UuidArgument.uuid())
                        .executes(c -> run(c, "freight")))))))))));
    }

    private static int run(CommandContext<CommandSourceStack> c, String action) {
        var actor = c.getSource().getPlayer();
        if (actor == null) return 0;
        var id = UuidArgument.getUuid(c, "order");
        try {
            var v = switch (action) {
                case "send" -> CourierJob.assign(actor, BlockPosArgument.getBlockPos(c, "core"), id,
                        UuidArgument.getUuid(c, "worker"), BlockPosArgument.getBlockPos(c, "receiver"),
                        IntegerArgumentType.getInteger(c, "count"));
                case "freight" -> CourierJob.assignFreight(actor, BlockPosArgument.getBlockPos(c, "core"), id,
                        UuidArgument.getUuid(c, "worker"), BlockPosArgument.getBlockPos(c, "receiver"),
                        IntegerArgumentType.getInteger(c, "count"), UuidArgument.getUuid(c, "horse"),
                        UuidArgument.getUuid(c, "cart"));
                case "cancel" -> CourierJob.cancel(actor, id);
                default -> CourierJob.status(actor, id);
            };
            var freight = CourierJob.book(actor.serverLevel()).owned(actor.getUUID(),id).freight;
            var mode = freight == null ? "у работника " + v.cargo().getCount() : "повозка " + freight.cart;
            boolean returning = v.phase() == CourierJob.Phase.RETURNING || v.phase() == CourierJob.Phase.CANCELLED;
            var route = returning ? "возврат к " + v.source().toShortString()
                    : v.source().toShortString() + " → " + v.receiver().toShortString();
            c.getSource().sendSuccess(() -> Component.literal("Доставка " + id + " " + v.phase()
                    + " · " + route
                    + " · заказано " + v.count() + ", " + mode + " " + v.reason()), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            c.getSource().sendFailure(Component.literal("Доставка недоступна. " + failure.getMessage()));
            return 0;
        }
    }
}
