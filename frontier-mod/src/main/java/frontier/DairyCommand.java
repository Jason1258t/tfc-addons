package frontier;

import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class DairyCommand {
    private DairyCommand() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-dairy")
                .then(Commands.argument("core", BlockPosArgument.blockPos())
                .then(Commands.argument("worker", UuidArgument.uuid())
                .then(Commands.argument("cow", UuidArgument.uuid())
                .then(Commands.argument("barrel", BlockPosArgument.blockPos()).executes(c -> {
                    var source = c.getSource();
                    try {
                        var context = SettlementService.context(source.getPlayerOrException(),
                                BlockPosArgument.getBlockPos(c, "core"), true);
                        DairyJob.get(context.level()).assign(context, UuidArgument.getUuid(c, "worker"),
                                UuidArgument.getUuid(c, "cow"), BlockPosArgument.getBlockPos(c, "barrel"));
                        source.sendSuccess(() -> Component.literal("Животноводу поручена одна дойка"), false);
                        return 1;
                    } catch (IllegalArgumentException | IllegalStateException failure) {
                        source.sendFailure(Component.literal("Дойка недоступна. В привате нужны права владельца и разрешение для FrontierDairy. " + failure.getMessage()));
                        return 0;
                    }
                }))))));
    }
}
