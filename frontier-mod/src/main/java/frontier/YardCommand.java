package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class YardCommand {
    private YardCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-yard")
                .then(Commands.argument("book",BlockPosArgument.blockPos()).executes(c->inspect(c,1))
                .then(Commands.argument("defect",IntegerArgumentType.integer(1))
                        .executes(c->inspect(c,IntegerArgumentType.getInteger(c,"defect"))))));
    }

    private static int inspect(CommandContext<CommandSourceStack> c,int index) throws CommandSyntaxException {
        var source=c.getSource();
        var owner=source.getPlayerOrException();
        var book=BlockPosArgument.getBlockPos(c,"book");
        try {
            var report=YardInspection.inspect(owner,book);
            if (report.valid()) {
                source.sendSuccess(()->Component.literal("Двор II готов. Проверено 398 позиций и проходы. "
                        +"Ступень не изменена. Для повышения ещё нужны земля, торговля и условия для жителей."),false);
                return 1;
            }
            var count=report.defects().size();
            int number=Math.min(index,count);
            var defect=report.defects().get(number-1);
            String header=report.pending()?"Проверка двора II отложена":"Двор II · совпало "+report.matched()+" из 398";
            var pos=book.getX()+" "+book.getY()+" "+book.getZ();
            String next=count>1?"\nДалее /frontier-yard "+pos+" "+(number%count+1):"";
            source.sendFailure(Component.literal(header+" · "+number+" из "+count+"\n"
                    +defect.pos().toShortString()+" · "+defect.message()+next));
            return 0;
        } catch (IllegalArgumentException | IllegalStateException issue) {
            source.sendFailure(Component.literal(issue.getMessage()));
            return 0;
        }
    }
}
