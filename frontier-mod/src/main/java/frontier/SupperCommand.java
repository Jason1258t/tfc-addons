package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import java.util.UUID;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SupperCommand {
    private SupperCommand() {}

    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.LOWEST)
    public static void inspect(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer owner) || !owner.isShiftKeyDown()
                || event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND
                || !owner.getMainHandItem().isEmpty() || !owner.getOffhandItem().isEmpty()
                || event.getUseBlock()==net.neoforged.neoforge.common.util.TriState.FALSE
                || !owner.canInteractWithBlock(event.getPos(),0)) return;
        var level=owner.serverLevel();
        var store=event.getPos();
        if (!level.hasChunkAt(store) || !(level.getBlockEntity(store) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest)) return;
        var title=chest.getPersistentData().getCompound(PrivateEmployment.KEY);
        if (!title.hasUUID("Town")) return;
        boolean proprietor=PrivateEmployment.marker(title.getUUID("Town"),owner.getUUID(),store.asLong()).equals(title);
        try {
            if (!proprietor && !PizzaMenu.visible(owner,store)) return;
            var text=SupperMenu.at(owner,store);
            owner.sendSystemMessage(text);
        } catch (IllegalArgumentException|IllegalStateException denied) {
            owner.sendSystemMessage(Component.literal("Кухня · "+denied.getMessage()));
        }
        event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        event.setCanceled(true);
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("frontier-supper");
        var pizza=Commands.literal("pizza");
        for (String action:new String[]{"post","hide","view","order","collect","cancel","discard","shelve","chill","ship","order_ship"})
            pizza.then(Commands.literal(action).then(Commands.argument("offer",UuidArgument.uuid()).executes(c->{
                var actor=c.getSource().getPlayer();
                if (actor==null) return 0;
                try {
                    var text=PizzaMenu.act(actor,UuidArgument.getUuid(c,"offer"),action);
                    c.getSource().sendSuccess(()->text,false);
                    return 1;
                } catch (IllegalArgumentException | IllegalStateException refused) {
                    c.getSource().sendFailure(Component.literal("Кухня · "+refused.getMessage()));
                    return 0;
                }
            })));
        root.then(pizza);
        root.then(Commands.literal("menu").executes(c->{
            var actor=c.getSource().getPlayer();
            if (actor==null) return 0;
            try {
                var text=SupperMenu.look(actor);
                c.getSource().sendSuccess(()->text,false);
                return 1;
            } catch (IllegalArgumentException|IllegalStateException refused) {
                c.getSource().sendFailure(Component.literal("Кухня · "+refused.getMessage()));
                return 0;
            }
        }));
        for (String action:new String[]{"single","order"}) root.then(Commands.literal(action)
                .then(Commands.argument("core",BlockPosArgument.blockPos())
                .then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("cook",UuidArgument.uuid())
                .then(Commands.argument("store",BlockPosArgument.blockPos())
                .then(Commands.argument("total",IntegerArgumentType.integer(1)).executes(c->run(c,action))))))));
        for (String action:new String[]{"open","close"})
            root.then(Commands.literal(action)
                    .then(Commands.argument("town",UuidArgument.uuid())
                    .then(Commands.argument("cook",UuidArgument.uuid())
                    .then(Commands.argument("store",BlockPosArgument.blockPos())
                    .then(Commands.argument("revision",LongArgumentType.longArg(0)).executes(c->service(c,action)))))));
        for (String action:new String[]{"track","withdraw"})
            root.then(Commands.literal(action).then(Commands.argument("order",UuidArgument.uuid())
                    .then(Commands.argument("worker",UuidArgument.uuid()).executes(c->run(c,action)))));
        root.then(Commands.literal("discard-pot").then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.literal("confirm").executes(c->run(c,"discard-pot")))));
        root.then(Commands.literal("collect").then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("portion",IntegerArgumentType.integer(1,2))
                .then(Commands.argument("price",IntegerArgumentType.integer(1)).executes(c->run(c,"collect"))))));
        root.then(Commands.literal("discard").then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("portion",IntegerArgumentType.integer(1,2))
                .then(Commands.literal("confirm").executes(c->run(c,"discard"))))));
        for (String action:new String[]{"status","cancel"})
            root.then(Commands.literal(action).then(Commands.argument("order",UuidArgument.uuid()).executes(c->run(c,action))));
        event.getDispatcher().register(root);
    }

    private static int service(CommandContext<CommandSourceStack> c,String action) {
        var owner=c.getSource().getPlayer();
        if (owner==null) return 0;
        try {
            var store=BlockPosArgument.getBlockPos(c,"store");
            boolean start=action.equals("open");
            DiningRoom.configure(owner,UuidArgument.getUuid(c,"town"),UuidArgument.getUuid(c,"cook"),
                    store,LongArgumentType.getLong(c,"revision"),start);
            c.getSource().sendSuccess(()->Component.literal(start
                    ?"Прилавок открыт. Жители сами выбирают обед и платят при получении."
                    :"Приём заказов жителей закрыт. Принятые заказы сохраняются."),false);
            return 1;
        } catch (IllegalStateException|IllegalArgumentException denied) {
            c.getSource().sendFailure(Component.literal("Кухня · "+denied.getMessage()));
            return 0;
        }
    }

    static void requirePlayerAction(ServerPlayer owner,UUID id) {
        var seats=KitchenJob.ownedBinding(owner,id).reservation();
        if (seats!=null && seats.worker())
            throw new IllegalArgumentException("Для заказа работника используйте его кнопку в /frontier-supper menu");
    }

    private static int run(CommandContext<CommandSourceStack> c,String action) {
        var actor=c.getSource().getPlayer();
        if (actor==null) return 0;
        var id=UuidArgument.getUuid(c,"order");
        try {
            if (action.equals("cancel") || action.equals("discard")) requirePlayerAction(actor,id);
            if (action.equals("discard-pot")) {
                var result=Supper.discardRemainder(actor,id);
                c.getSource().sendSuccess(()->Component.literal("OK".equals(result)
                        ?"Остаток из котелка списан без оплаты. Заберите испорченное блюдо из сундука."
                        :"Остаток уже списан."),false);
                return 1;
            }
            if (action.equals("track") || action.equals("withdraw")) {
                var worker=UuidArgument.getUuid(c,"worker");
                if (action.equals("withdraw")) {
                    if (!Supper.discardable(actor,id,1)) throw new IllegalArgumentException("Для списания нужна испорченная порция");
                    if (KeeperLunch.privateOrder(actor,id)) KeeperLunch.cancel(actor,worker,id);
                    else MunicipalLunch.cancel(actor,worker,id);
                    c.getSource().sendSuccess(()->Component.literal("Заказ работника снят без оплаты."),false);
                    return 1;
                }
                var text=SupperMenu.worker(actor,worker,id);
                c.getSource().sendSuccess(()->text,false);
                return 1;
            }
            if (action.equals("discard")) {
                int portion=IntegerArgumentType.getInteger(c,"portion");
                var result=Supper.discard(actor,id,portion);
                c.getSource().sendSuccess(()->Component.literal("Порция №"+portion+("OK".equals(result)
                        ?" списана без оплаты. Испорченная еда осталась в сундуке.":" уже списана.")),false);
                return 1;
            }
            if (action.equals("collect")) {
                int slot=IntegerArgumentType.getInteger(c,"portion");
                var answer=Supper.collect(actor,id,slot,IntegerArgumentType.getInteger(c,"price"));
                var text=Component.literal("Порция "+slot+
                        ("OK".equals(answer)?" выдана за "+Supper.EACH+" spur":" уже выдана"));
                text.append(SupperMenu.actions(actor,Supper.status(actor,id)));
                c.getSource().sendSuccess(()->text,false);
                return 1;
            }
            var v=switch(action) {
                case "single" -> Supper.single(actor,BlockPosArgument.getBlockPos(c,"core"),id,
                        UuidArgument.getUuid(c,"cook"),BlockPosArgument.getBlockPos(c,"store"),
                        IntegerArgumentType.getInteger(c,"total"));
                case "order" -> Supper.order(actor,BlockPosArgument.getBlockPos(c,"core"),id,
                        UuidArgument.getUuid(c,"cook"),BlockPosArgument.getBlockPos(c,"store"),
                        IntegerArgumentType.getInteger(c,"total"));
                case "cancel" -> Supper.cancel(actor,id);
                default -> Supper.status(actor,id);
            };
            String stage=switch(KitchenJob.Phase.valueOf(v.phase())) {
                case PICKUP -> "подбор продуктов";
                case LOAD,IGNITE,COOK -> "приготовление";
                case RETURN -> "доставка заказа";
                case DONE -> "готово";
                case CANCELLED -> "отменён";
                case HELD -> "нужна сверка";
            };
            var text=Component.literal("Овощной суп · "+stage+" · получено "+v.sold()
                    +"/"+SupperMenu.size(v)+" · списано "+v.discarded()+" · по "+Supper.EACH+" spur при выдаче");
            text.append(SupperMenu.actions(actor,v));
            c.getSource().sendSuccess(()->text,false);
            return 1;
        } catch (IllegalStateException|IllegalArgumentException denied) {
            c.getSource().sendFailure(Component.literal("Кухня · "+denied.getMessage()));
            return 0;
        }
    }
}
