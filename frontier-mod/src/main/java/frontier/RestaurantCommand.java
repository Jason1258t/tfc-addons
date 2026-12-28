package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class RestaurantCommand {
    private RestaurantCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("frontier-restaurant");
        for (String action:new String[]{"open","menu","needs"})
            root.then(Commands.literal(action).then(Commands.argument("meal",UuidArgument.uuid())
                    .executes(c->run(c,action))));
        for (String action:new String[]{"buy","return"})
            root.then(Commands.literal(action).then(Commands.argument("meal",UuidArgument.uuid())
                    .then(Commands.argument("receipt",UuidArgument.uuid()).executes(c->run(c,action)))));
        root.then(Commands.literal("keeper").then(Commands.argument("meal",UuidArgument.uuid())
                .then(Commands.argument("keeper",UuidArgument.uuid())
                .then(Commands.argument("receipt",UuidArgument.uuid()).executes(c->run(c,"keeper"))))));
        root.then(Commands.literal("restock")
                .then(Commands.argument("meal",UuidArgument.uuid())
                .then(Commands.argument("order",UuidArgument.uuid())
                .then(Commands.argument("keeper",UuidArgument.uuid())
                .then(Commands.argument("item",ResourceLocationArgument.id())
                .then(Commands.argument("ceiling",IntegerArgumentType.integer(1,100000000))
                .executes(c->run(c,"restock"))))))));
        event.getDispatcher().register(root);
    }

    private static Component click(String label, String action) {
        return Component.literal(" ["+label+"]").withStyle(s->s.withColor(ChatFormatting.DARK_GREEN)
                .withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,"/frontier-restaurant "+action)));
    }

    private static int run(CommandContext<CommandSourceStack> c, String action) {
        var actor=c.getSource().getPlayer();
        if (actor==null) return 0;
        var meal=UuidArgument.getUuid(c,"meal");
        try {
            Component message=switch (action) {
                case "open","menu" -> {
                    var v=action.equals("open") ? Restaurant.open(actor,meal) : Restaurant.menu(actor,meal);
                    var text=Component.literal("Овощной суп · "+v.price()+" spur за миску · осталось "+v.available()
                            +" · продано "+v.sold()+" · возвращено мисок "+v.returned());
                    if (v.available()>0) text.append(click("Заказать","buy "+meal+" "+UUID.randomUUID()));
                    yield text;
                }
                case "needs" -> {
                    var n=Restaurant.needs(actor,meal);
                    yield Component.literal("Для новой партии не хватает моркови × "+n.carrots()+", капусты × "+n.cabbage()
                            +", дубовых поленьев × "+n.logs()+", мисок × "+n.bowls()+". Проверьте воду в котелке.");
                }
                case "keeper" -> {
                    var v=KeeperLunch.request(actor,meal,UuidArgument.getUuid(c,"keeper"),UuidArgument.getUuid(c,"receipt"));
                    String state=switch(v.phase()) {
                        case "WALKING" -> "Кладовщик идёт к прилавку";
                        case "PAID" -> "Суп оплачен";
                        case "EATING" -> "Кладовщик ест";
                        case "EATEN" -> "Ожидается возврат миски";
                        case "DONE" -> "Обед завершён, миска возвращена";
                        default -> "Нужна сверка оплаты";
                    };
                    yield Component.literal(state+" · заработано "+v.paid()+" spur · остаток "+v.balance()+" spur");
                }
                case "restock" -> {
                    var v=Restaurant.restock(actor,meal,UuidArgument.getUuid(c,"order"),UuidArgument.getUuid(c,"keeper"),
                            ResourceLocationArgument.getId(c,"item").toString(),IntegerArgumentType.getInteger(c,"ceiling"));
                    yield Component.literal("Заказ снабжения "+v.order()+" · "+v.phase());
                }
                case "buy" -> {
                    var id=UuidArgument.getUuid(c,"receipt");
                    String answer=Restaurant.buy(actor,meal,id);
                    yield Component.literal(("OK".equals(answer) ? "Суп выдан" : "Уже оплачено")+" · квитанция "+id)
                            .append(click("Вернуть миску после еды","return "+meal+" "+id));
                }
                default -> {
                    String answer=Restaurant.returnBowl(actor,meal,UuidArgument.getUuid(c,"receipt"));
                    yield Component.literal("OK".equals(answer) ? "Спасибо, миска принята." : "Миска уже возвращена.");
                }
            };
            c.getSource().sendSuccess(()->message,false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException denied) {
            c.getSource().sendFailure(Component.literal("Ресторан · "+denied.getMessage()));
            return 0;
        }
    }
}
