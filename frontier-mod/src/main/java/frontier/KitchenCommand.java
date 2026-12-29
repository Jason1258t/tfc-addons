package frontier;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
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
        root.then(Commands.literal("receive")
                .then(Commands.argument("pantry",BlockPosArgument.blockPos())
                .then(Commands.argument("counter",BlockPosArgument.blockPos())
                    .executes(c->receive(c,false))
                    .then(Commands.literal("confirm").then(Commands.argument("token",LongArgumentType.longArg())
                            .executes(c->receive(c,true)))))));
        event.getDispatcher().register(root);
    }

    private static String coords(BlockPos p) {return p.getX()+" "+p.getY()+" "+p.getZ();}

    private static Component waybill(BlockPos from,BlockPos counter,KitchenPantry.View offer,boolean confirm) {
        var text=Component.literal(offer.item()+" ×"+offer.count()+" · дата TFC "+offer.date()
                +" · кладовая "+from.toShortString()+" → кухня "+counter.toShortString());
        if (confirm) text.append(" · принято. Для варки нужен заказ.");
        else text.append(Component.literal(" [Принять на кухню]").withStyle(s->s.withColor(ChatFormatting.DARK_GREEN)
                .withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                        "/frontier-kitchen receive "+coords(from)+" "+coords(counter)+" confirm "+offer.token()))));
        return text;
    }

    @SubscribeEvent public static void leave(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer owner) KitchenPantry.clear(owner);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer owner) KitchenPantry.clear(owner);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void inspect(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer owner) || event.getHand()!=InteractionHand.MAIN_HAND
                || !owner.isShiftKeyDown() || !owner.getMainHandItem().isEmpty()
                || event.getUseBlock()==TriState.FALSE || !owner.canInteractWithBlock(event.getPos(),0)) return;
        var level=owner.serverLevel();
        var from=event.getPos();
        if (!level.hasChunkAt(from) || !level.getBlockState(from).is(Blocks.CHEST)) return;
        var visit=KitchenPantry.take(owner);
        if (visit==null) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        try {
            var offer=KitchenPantry.inspect(owner,from,visit);
            owner.sendSystemMessage(waybill(from,visit.point().store(),offer,false));
            event.setCancellationResult(InteractionResult.SUCCESS);
        } catch (IllegalArgumentException|IllegalStateException issue) {
            owner.sendSystemMessage(Component.literal("Поставка недоступна. "+issue.getMessage()));
        }
    }

    private static int receive(CommandContext<CommandSourceStack> c,boolean confirm) {
        var owner=c.getSource().getPlayer();
        if (owner==null) return 0;
        var from=BlockPosArgument.getBlockPos(c,"pantry");
        var counter=BlockPosArgument.getBlockPos(c,"counter");
        try {
            var offer=confirm?KitchenPantry.accept(owner,from,counter,LongArgumentType.getLong(c,"token"))
                    :KitchenPantry.inspect(owner,from,counter);
            c.getSource().sendSuccess(()->waybill(from,counter,offer,confirm),false);
            return 1;
        } catch (IllegalArgumentException|IllegalStateException issue) {
            c.getSource().sendFailure(Component.literal("Поставка недоступна. "+issue.getMessage()));
            return 0;
        }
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
            String pause=KitchenJob.pause(owner,order);
            c.getSource().sendSuccess(()->Component.literal("Кухня "+order+" · "+stage+" · порций "+v.served()+"/"+count+" "+pause),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException error) {
            c.getSource().sendFailure(Component.literal("Кухня недоступна. "+error.getMessage()));
            return 0;
        }
    }
}
