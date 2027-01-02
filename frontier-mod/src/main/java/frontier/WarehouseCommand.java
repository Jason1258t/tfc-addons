package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.List;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class WarehouseCommand {
    private WarehouseCommand() {}
    private static final int PAGE=8;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var core=Commands.argument("core",BlockPosArgument.blockPos());
        for (String action:List.of("preview","reserve")) {
            var corner=Commands.argument("corner",BlockPosArgument.blockPos());
            for (var front:Direction.Plane.HORIZONTAL) {
                var side=Commands.literal(front.name().toLowerCase(Locale.ROOT))
                        .executes(c->run(c,action,front,1));
                if (action.equals("preview")) side.then(Commands.argument("page",IntegerArgumentType.integer(1))
                        .executes(c->run(c,action,front,IntegerArgumentType.getInteger(c,"page"))));
                corner.then(side);
            }
            core.then(Commands.literal(action).then(corner));
        }
        core.then(Commands.literal("cancel").then(Commands.argument("id",UuidArgument.uuid())
                .executes(c->run(c,"cancel",null,1))));
        core.then(Commands.literal("list").executes(c->run(c,"list",null,1))
                .then(Commands.argument("page",IntegerArgumentType.integer(1))
                        .executes(c->run(c,"list",null,IntegerArgumentType.getInteger(c,"page")))));
        event.getDispatcher().register(Commands.literal("frontier-warehouse").then(core));
    }

    private static void send(CommandSourceStack src,String message) {
        src.sendSuccess(()->Component.literal(message),false);
    }

    private static void rows(CommandSourceStack src,String label,int page,List<String> lines) {
        int pages=Math.max(1,(lines.size()+PAGE-1)/PAGE);
        Territory.require(page<=pages,"Последняя страница · "+pages);
        send(src,label+" · "+lines.size()+" · стр. "+page+"/"+pages);
        for (int i=(page-1)*PAGE;i<Math.min(lines.size(),page*PAGE);i++) send(src,lines.get(i));
    }

    private static int run(CommandContext<CommandSourceStack> c,String action,Direction front,int page)
            throws CommandSyntaxException {
        var src=c.getSource();
        var actor=src.getPlayerOrException();
        var core=BlockPosArgument.getBlockPos(c,"core");
        try {
            if (action.equals("cancel")) {
                WarehousePlan.cancel(actor,core,UuidArgument.getUuid(c,"id"));
                send(src,"Бронь свободной площадки снята");
            } else if (action.equals("list")) {
                rows(src,"Брони складов",page,WarehousePlan.bookings(actor,core).stream()
                        .map(b->b.id()+" · "+b.corner().toShortString()+" · "+b.front()
                                +(b.touched()?" · начаты работы":"")).toList());
            } else {
                var corner=BlockPosArgument.getBlockPos(c,"corner");
                if (action.equals("reserve")) {
                    var id=WarehousePlan.reserve(actor,core,corner,front);
                    send(src,"Склад · бронь "+id+" · материалы и деньги не списаны");
                } else {
                    var result=WarehousePlan.preview(actor,core,corner,front);
                    if (result.clear()) send(src,result.summary());
                    else rows(src,"Конфликты склада",page,result.conflicts().stream()
                            .map(WarehousePlan.Conflict::describe).toList());
                }
            }
            return 1;
        } catch (IllegalArgumentException | IllegalStateException denied) {
            src.sendFailure(Component.literal(denied.getMessage()));
            return 0;
        }
    }

    // Remember ordinary player work even when someone later puts the original block back.
    // These observers run after the placement guard. A denied attempt must not start a build.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void placed(BlockEvent.EntityPlaceEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            var land=Territory.get(level);
            if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
                for (var snapshot:multi.getReplacedBlockSnapshots()) land.touched(snapshot.getPos());
            } else land.touched(event.getPos());
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void broken(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var pos=event.getPos();
        if (event.getState().getBlock() instanceof ChestBlock) {
            boolean busy;
            try { busy=CourierJob.book(level).occupied(pos); }
            catch (IllegalStateException unavailable) {
                // An unreadable journal must not freeze unrelated chests across the dimension.
                busy=level.getBlockEntity(pos) instanceof ChestBlockEntity chest
                        && chest.getPersistentData().contains(CourierOrder.KEY);
            }
            if (busy) {
                event.setCanceled(true);
                event.getPlayer().displayClientMessage(Component.literal("Сначала завершите доставку или верните груз"),true);
                return;
            }
        }
        Territory.get(level).touched(pos);
    }
}
