package frontier;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.core.BlockPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SurveyCommand {
    private SurveyCommand() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var core=Commands.argument("core",BlockPosArgument.blockPos());
        core.then(Commands.literal("list").executes(c->run(c,"list"))
                .then(Commands.argument("page",IntegerArgumentType.integer(1,1024)).executes(c->run(c,"page"))));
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
    private static String xyz(BlockPos p) {
        return p.getX()+" "+p.getY()+" "+p.getZ();
    }
    private static Component edit(BlockPos core,LandSurvey.Finding f) {
        String text="/frontier-survey "+xyz(core)+" revise "+f.id()+" "+f.version()+" "
                +f.use().name().toLowerCase(Locale.ROOT)+" "+xyz(f.low())+" "+xyz(f.high());
        return Component.literal(f.describe()+" [изменить]").withStyle(s->s
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,text))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal("Уточните назначение и углы. Оставшиеся части сохранят защиту."))));
    }
    private static int run(CommandContext<CommandSourceStack> cmd,String action) throws CommandSyntaxException {
        var source=cmd.getSource();
        var actor=source.getPlayerOrException();
        try {
            var core=BlockPosArgument.getBlockPos(cmd,"core");
            var c=SettlementService.context(actor,core,true);
            if (!actor.getUUID().equals(c.town().owner())) throw new IllegalArgumentException("Нужен владелец");
            if (action.equals("revise")) {
                var f=LandSurvey.revise(c,UuidArgument.getUuid(cmd,"id"),LongArgumentType.getLong(cmd,"version"),
                        BlockPosArgument.getBlockPos(cmd,"first"),BlockPosArgument.getBlockPos(cmd,"last"),
                        LandSurvey.Use.valueOf(StringArgumentType.getString(cmd,"use").toUpperCase(Locale.ROOT)));
                source.sendSuccess(()->Component.literal("Контур уточнён без передачи имущества · ").append(edit(core,f)),false);
            } else {
                var rows=action.equals("scan")?LandSurvey.scan(c,BlockPosArgument.getBlockPos(cmd,"first"),
                        BlockPosArgument.getBlockPos(cmd,"last"),false):LandSurvey.get(c.level()).list(c.town().id());
                int page=action.equals("page")?IntegerArgumentType.getInteger(cmd,"page"):1;
                int pages=Math.max(1,(rows.size()+9)/10);
                if (page>pages) throw new IllegalArgumentException("Последняя страница · "+pages);
                source.sendSuccess(()->Component.literal("Объектов · "+rows.size()+" · страница "+page+"/"+pages
                        +" · право собственности не изменено"),false);
                rows.stream().skip(10L*(page-1)).limit(10).forEach(f->source.sendSuccess(()->edit(core,f),false));
                if (pages>1) source.sendSuccess(()->Component.literal("Все объекты · /frontier-survey "+xyz(core)+" list <страница>"),false);
            }
            return 1;
        } catch (IllegalArgumentException|IllegalStateException ex) {
            source.sendFailure(Component.literal("Обследование · "+ex.getMessage()));
            return 0;
        }
    }
}
