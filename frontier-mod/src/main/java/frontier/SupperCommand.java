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
public final class SupperCommand {
    private SupperCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("frontier-supper");
        root.then(Commands.literal("order")
                .then(Commands.argument("core",BlockPosArgument.blockPos())
                .then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("cook",UuidArgument.uuid())
                .then(Commands.argument("store",BlockPosArgument.blockPos())
                .then(Commands.argument("total",IntegerArgumentType.integer(1)).executes(c->run(c,"order"))))))));
        root.then(Commands.literal("collect").then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("portion",IntegerArgumentType.integer(1,2))
                .then(Commands.argument("price",IntegerArgumentType.integer(1)).executes(c->run(c,"collect"))))));
        for (String action:new String[]{"status","cancel"})
            root.then(Commands.literal(action).then(Commands.argument("order",UuidArgument.uuid()).executes(c->run(c,action))));
        event.getDispatcher().register(root);
    }

    private static int run(CommandContext<CommandSourceStack> c,String action) {
        var actor=c.getSource().getPlayer();
        if (actor==null) return 0;
        var id=UuidArgument.getUuid(c,"order");
        try {
            if (action.equals("collect")) {
                int slot=IntegerArgumentType.getInteger(c,"portion");
                var answer=Supper.collect(actor,id,slot,IntegerArgumentType.getInteger(c,"price"));
                c.getSource().sendSuccess(()->Component.literal("Порция "+slot+
                        ("OK".equals(answer)?" выдана за 6 spur":" уже выдана")),false);
                return 1;
            }
            var v=switch(action) {
                case "order" -> Supper.order(actor,BlockPosArgument.getBlockPos(c,"core"),id,
                        UuidArgument.getUuid(c,"cook"),BlockPosArgument.getBlockPos(c,"store"),
                        IntegerArgumentType.getInteger(c,"total"));
                case "cancel" -> Supper.cancel(actor,id);
                default -> Supper.status(actor,id);
            };
            String stage=switch(KitchenJob.Phase.valueOf(v.phase())) {
                case PICKUP -> "подбор продуктов";
                case LOAD,IGNITE,COOK -> "приготовление";
                case RETURN -> "повар несёт заказ";
                case DONE -> "готово";
                case CANCELLED -> "отменён";
                case HELD -> "нужна сверка";
            };
            c.getSource().sendSuccess(()->Component.literal("Заказ "+id+" · "+stage+" · получено "+v.sold()
                    +"/2 · по 6 spur при выдаче · квитанции 1 и 2 — "+v.first()+", "+v.second()+" "+v.reason()),false);
            return 1;
        } catch (IllegalStateException|IllegalArgumentException denied) {
            c.getSource().sendFailure(Component.literal("Кухня · "+denied.getMessage()));
            return 0;
        }
    }
}
