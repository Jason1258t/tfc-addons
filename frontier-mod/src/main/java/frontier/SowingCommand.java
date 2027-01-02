package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SowingCommand {
    private SowingCommand() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("frontier-sow");
        root.then(Commands.literal("cancel").then(Commands.argument("order",UuidArgument.uuid())
                .executes(c->run(c,"cancel"))));
        var farmer=Commands.argument("farmer",UuidArgument.uuid());
        farmer.then(Commands.literal("status").executes(c->run(c,"status")));
        for (var side:new String[]{"south","north"}) {
            var tail=Commands.argument("length",IntegerArgumentType.integer(2,12))
                    .then(Commands.argument("order",UuidArgument.uuid()).executes(c->run(c,side)));
            farmer.then(Commands.literal(side).then(Commands.argument("horse",UuidArgument.uuid())
                    .then(Commands.argument("drill",UuidArgument.uuid())
                            .then(Commands.argument("first",BlockPosArgument.blockPos()).then(tail)))));
        }
        root.then(Commands.argument("core",BlockPosArgument.blockPos()).then(farmer));
        event.getDispatcher().register(root);
    }

    private static int run(CommandContext<CommandSourceStack> c,String mode) throws CommandSyntaxException {
        var src=c.getSource();
        var owner=src.getPlayerOrException();
        try {
            SowingJob.View view;
            if (mode.equals("cancel")) view=SowingJob.cancel(owner,UuidArgument.getUuid(c,"order"));
            else {
                var core=BlockPosArgument.getBlockPos(c,"core");
                var farmer=UuidArgument.getUuid(c,"farmer");
                if (mode.equals("status")) {
                    var town=SettlementService.context(owner,core,true).town();
                    if (!owner.getUUID().equals(town.owner()) || town.independent(farmer)==null)
                        throw new IllegalArgumentException("Чужое хозяйство");
                    view=SowingJob.view(owner.serverLevel(),farmer);
                    if (view==null) throw new IllegalArgumentException("Нет поручений");
                } else view=SowingJob.assign(owner,core,farmer,UuidArgument.getUuid(c,"order"),
                        UuidArgument.getUuid(c,"horse"),UuidArgument.getUuid(c,"drill"),
                        BlockPosArgument.getBlockPos(c,"first"),mode.equals("north")?Direction.NORTH:Direction.SOUTH,
                        IntegerArgumentType.getInteger(c,"length"));
            }
            String label=view.crop().equals(FieldCrop.BARLEY.id)?FieldCrop.BARLEY.label:FieldCrop.CABBAGE.label;
            src.sendSuccess(()->Component.literal("Сеялка "+view.order()+" · "+label+" · "+view.phase()+" / "+view.status()
                    +" · посеяно "+view.planted()+"/"+view.total()+" · остаток "+view.remaining()),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException error) {
            src.sendFailure(Component.literal("Посев недоступен. "+error.getMessage()));
            return 0;
        }
    }
}
