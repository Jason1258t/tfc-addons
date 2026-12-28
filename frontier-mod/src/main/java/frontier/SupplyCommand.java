package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SupplyCommand {
    private SupplyCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-supply")
                .then(Commands.argument("core", BlockPosArgument.blockPos())
                .then(Commands.argument("order", UuidArgument.uuid())
                .then(Commands.argument("worker", UuidArgument.uuid())
                .then(Commands.argument("receiver", BlockPosArgument.blockPos())
                .then(Commands.argument("item", ResourceLocationArgument.id())
                .then(Commands.argument("count", IntegerArgumentType.integer(1,99))
                .then(Commands.argument("maxUnitSpur", IntegerArgumentType.integer(1,100_000_000))
                .executes(SupplyCommand::run)))))))));
    }

    private static int run(CommandContext<CommandSourceStack> c) {
        var buyer = c.getSource().getPlayer();
        if (buyer == null) return 0;
        var id = UuidArgument.getUuid(c, "order");
        try {
            var view = SupplyOrder.request(buyer, BlockPosArgument.getBlockPos(c, "core"), id,
                    UuidArgument.getUuid(c, "worker"), BlockPosArgument.getBlockPos(c, "receiver"),
                    ResourceLocationArgument.getId(c, "item").toString(), IntegerArgumentType.getInteger(c, "count"),
                    IntegerArgumentType.getInteger(c, "maxUnitSpur"));
            var p = CourierJob.book(buyer.serverLevel()).owned(buyer.getUUID(), id).purchase;
            c.getSource().sendSuccess(() -> Component.literal("Снабжение " + id + " · " + p.item() + " × "
                    + view.count() + " · оплачено " + p.unit() * view.count() + " spur · фермер " + p.farmer()
                    + " · " + view.phase() + " " + view.reason()), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            c.getSource().sendFailure(Component.literal("Снабжение недоступно. " + failure.getMessage()));
            return 0;
        }
    }
}
