package frontier;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import frontier.LandDevelopment.View;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Owner operations use the same authoritative checks as the settlement ledger. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class DevelopmentCommand {
    private DevelopmentCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var core=Commands.argument("core",BlockPosArgument.blockPos());
        for (String action:List.of("preview","start"))
            core.then(Commands.literal(action).then(Commands.argument("worker",UuidArgument.uuid())
                    .then(Commands.argument("first",BlockPosArgument.blockPos())
                    .then(Commands.argument("last",BlockPosArgument.blockPos()).executes(c->run(c,action))))));
        core.then(Commands.literal("list").executes(c->run(c,"list")));
        for (String action:List.of("pause","resume","cancel","approve"))
            core.then(Commands.literal(action).then(Commands.argument("id",UuidArgument.uuid())
                    .executes(c->run(c,action))));
        event.getDispatcher().register(Commands.literal("frontier-development").then(core));
    }

    private static String summary(View j) {
        return (j.id()==null?"Смета":j.id().toString())+" · "+j.status()+"\n"
                +"Землемер "+j.worker()+" · пройдено "+j.visited()+" из "+j.total()+" · новых клеток "+j.area()+"\n"
                +"Казна · смета "+j.budget()+" spur · в резерве "+j.held()+" · выплачено "+j.paid();
    }
    private static String route(View j) {
        return "\nКонтрольные точки · "+LandDevelopment.points(j).stream()
                .map(BlockPos::toShortString).collect(Collectors.joining(" → "))+" → возврат в мастерскую";
    }
    private static int run(CommandContext<CommandSourceStack> args,String action) throws CommandSyntaxException {
        var source=args.getSource();
        var player=source.getPlayerOrException();
        try {
            var c=SettlementService.context(player,BlockPosArgument.getBlockPos(args,"core"),false);
            if (action.equals("list")) {
                var history=LandDevelopment.list(c);
                var land=Territory.get(c.level());
                String header="Площадь "+land.area(c.town().id())+" из "+LandDevelopment.limit(c)
                        +" · бронь "+LandDevelopment.reserved(c)+" · последние выезды";
                source.sendSuccess(()->Component.literal(header),false);
                history.reversed().stream().limit(8).forEach(j->source.sendSuccess(()->Component.literal(summary(j)),false));
                return 1;
            }
            View result;
            if (action.equals("preview") || action.equals("start")) {
                var worker=UuidArgument.getUuid(args,"worker");
                var first=BlockPosArgument.getBlockPos(args,"first");
                var last=BlockPosArgument.getBlockPos(args,"last");
                result=action.equals("preview")?LandDevelopment.preview(c,worker,first,last)
                        :LandDevelopment.start(c,UUID.randomUUID(),worker,first,last);
            } else {
                var id=UuidArgument.getUuid(args,"id");
                result=switch (action) {
                    case "pause" -> LandDevelopment.pause(c,id);
                    case "resume" -> LandDevelopment.resume(c,id);
                    case "cancel" -> LandDevelopment.cancel(c,id);
                    case "approve" -> LandDevelopment.approve(c,id);
                    default -> throw new IllegalArgumentException("Неизвестное действие");
                };
            }
            source.sendSuccess(()->Component.literal(summary(result)+route(result)),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException issue) {
            source.sendFailure(Component.literal("Освоение недоступно. "+issue.getMessage()));
            return 0;
        }
    }
}
