package frontier;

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
public final class KitchenCommand {
    private KitchenCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("frontier-kitchen");
        for (String action:new String[]{"status","cancel"})
            root.then(Commands.literal(action).then(Commands.argument("order",UuidArgument.uuid())
                    .executes(c->run(c,action))));
        for (String action:new String[]{"soup","local"})
            root.then(Commands.literal(action)
                .then(Commands.argument("core",BlockPosArgument.blockPos())
                .then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("cook",UuidArgument.uuid())
                .then(Commands.argument("store",BlockPosArgument.blockPos())
                .executes(c->run(c,action)))))));
        event.getDispatcher().register(root);
    }

    private static int run(CommandContext<CommandSourceStack> c, String action) {
        var owner=c.getSource().getPlayer();
        if (owner==null) return 0;
        var order=UuidArgument.getUuid(c,"order");
        try {
            if (action.equals("cancel")) SupperCommand.requirePlayerAction(owner,order);
            var v=switch (action) {
                case "soup" -> KitchenJob.assign(owner,BlockPosArgument.getBlockPos(c,"core"),order,
                        UuidArgument.getUuid(c,"cook"),BlockPosArgument.getBlockPos(c,"store"));
                case "local" -> KitchenJob.local(owner,BlockPosArgument.getBlockPos(c,"core"),order,
                        UuidArgument.getUuid(c,"cook"),BlockPosArgument.getBlockPos(c,"store"));
                case "cancel" -> KitchenJob.cancel(owner,order);
                default -> KitchenJob.status(owner,order);
            };
            var stage=switch (KitchenJob.Phase.valueOf(v.phase())) {
                case PICKUP -> "подбор ингредиентов";
                case LOAD -> "доставка к котелку";
                case IGNITE -> "розжиг";
                case COOK -> "варка и раздача";
                case RETURN -> "доставка супа";
                case DONE -> "завершено";
                case HELD -> "приостановлено";
                case CANCELLED -> "отменено";
            };
            int count=KitchenJob.ownedBinding(owner,order).count();
            c.getSource().sendSuccess(()->Component.literal("Кухня "+order+" · "+stage+" · порций "+v.served()+"/"+count+" "+v.reason()),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException error) {
            c.getSource().sendFailure(Component.literal("Кухня недоступна. "+error.getMessage()));
            return 0;
        }
    }
}
