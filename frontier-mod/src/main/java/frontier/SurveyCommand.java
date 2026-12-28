package frontier;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SurveyCommand {
    private SurveyCommand() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var core=Commands.argument("core",BlockPosArgument.blockPos());
        core.then(Commands.literal("list").executes(c->run(c,"list")));
        core.then(Commands.literal("scan").then(Commands.argument("first",BlockPosArgument.blockPos())
                .then(Commands.argument("last",BlockPosArgument.blockPos()).executes(c->run(c,"scan")))));
        var use=Commands.argument("use",StringArgumentType.word()).suggests((c,b)->SharedSuggestionProvider.suggest(
                Arrays.stream(LandSurvey.Use.values()).map(u->u.name().toLowerCase(Locale.ROOT)),b));
        core.then(Commands.literal("revise").then(Commands.argument("id",UuidArgument.uuid())
                .then(Commands.argument("version",LongArgumentType.longArg(1))
                .then(use.then(Commands.argument("first",BlockPosArgument.blockPos())
                .then(Commands.argument("last",BlockPosArgument.blockPos()).executes(c->run(c,"revise"))))))));
        e.getDispatcher().register(Commands.literal("frontier-survey").then(core));
    }
    private static int run(CommandContext<CommandSourceStack> cmd,String action) throws CommandSyntaxException {
        var source=cmd.getSource();
        var actor=source.getPlayerOrException();
        try {
            var c=SettlementService.context(actor,BlockPosArgument.getBlockPos(cmd,"core"),true);
            if (!actor.getUUID().equals(c.town().owner())) throw new IllegalArgumentException("Нужен владелец");
            if (action.equals("revise")) {
                var f=LandSurvey.revise(c,UuidArgument.getUuid(cmd,"id"),LongArgumentType.getLong(cmd,"version"),
                        BlockPosArgument.getBlockPos(cmd,"first"),BlockPosArgument.getBlockPos(cmd,"last"),
                        LandSurvey.Use.valueOf(StringArgumentType.getString(cmd,"use").toUpperCase(Locale.ROOT)));
                source.sendSuccess(()->Component.literal("Контур уточнён без передачи имущества · "+f.describe()),false);
            } else {
                var rows=action.equals("scan")?LandSurvey.scan(c,BlockPosArgument.getBlockPos(cmd,"first"),
                        BlockPosArgument.getBlockPos(cmd,"last"),false):LandSurvey.get(c.level()).list(c.town().id());
                source.sendSuccess(()->Component.literal("Объектов · "+rows.size()+" · право собственности не изменено"),false);
                rows.stream().limit(30).forEach(f->source.sendSuccess(()->Component.literal(f.describe()),false));
            }
            return 1;
        } catch (IllegalArgumentException|IllegalStateException ex) {
            source.sendFailure(Component.literal("Обследование · "+ex.getMessage()));
            return 0;
        }
    }
}
