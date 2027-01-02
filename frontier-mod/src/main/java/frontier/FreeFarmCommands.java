package frontier;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Provisional player interface for a farmer's sale. Only the server chooses a price and a tax rate. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class FreeFarmCommands {
    private FreeFarmCommands() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-farm")
            .then(Commands.literal("rate")
                .then(Commands.argument("core",BlockPosArgument.blockPos())
                .then(Commands.argument("percent",IntegerArgumentType.integer(0,100))
                .executes(c -> run(c, player -> {
                    int percent=IntegerArgumentType.getInteger(c,"percent");
                    FreeFarmCounter.rate(player,BlockPosArgument.getBlockPos(c,"core"),percent*100);
                    return Component.literal("Ставка хозяйств со следующего расчётного периода составит "+percent+" %.");
                })))))
            .then(Commands.literal("offer").then(Commands.argument("farmer",UuidArgument.uuid())
                .executes(c -> run(c, player -> quote(player,UuidArgument.getUuid(c,"farmer"))))))
            .then(Commands.literal("buy").then(Commands.argument("farmer",UuidArgument.uuid())
                .then(Commands.argument("lot",UuidArgument.uuid())
                .then(Commands.argument("amount",IntegerArgumentType.integer(1,64))
                .then(Commands.argument("id",UuidArgument.uuid())
                .executes(c -> run(c,player -> purchase(player,c)))))))));
    }

    private static Component quote(ServerPlayer player, UUID npc) {
        var rows=Component.empty();
        for (var offer:FreeFarmCounter.offers(player,npc)) {
            if (!rows.getSiblings().isEmpty()) rows.append("\n");
            rows.append(line(npc,offer));
        }
        return rows;
    }

    private static Component line(UUID npc,FreeFarmCounter.Offer offer) {
        var text=Component.literal("Фермер предлагает ").append(offer.item().getHoverName())
                .append(" × "+offer.available()+" по "+offer.price()+" spur. Нужна точная сумма.");
        for (int n=1;n<=offer.available();n++) {
            var cmd="/frontier-farm buy "+npc+" "+offer.lot()+" "+n+" "+UUID.randomUUID();
            text.append(" ").append(Component.literal("["+n+" шт. за "+n*offer.price()+"]")
                    .withStyle(s->s.withColor(ChatFormatting.DARK_GREEN).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,cmd))));
        }
        return text;
    }

    private static Component purchase(ServerPlayer player,CommandContext<CommandSourceStack> c) {
        var result=FreeFarmCounter.buy(player,UuidArgument.getUuid(c,"farmer"),UuidArgument.getUuid(c,"lot"),
                IntegerArgumentType.getInteger(c,"amount"),UuidArgument.getUuid(c,"id"));
        var receipt=result.receipt();
        return switch(result.status()) {
            case "OK" -> Component.literal("Куплено "+receipt.count()+" шт. за "+receipt.spur()+" spur. Квитанция "+receipt.id());
            case "REPLAY" -> Component.literal("Покупка уже выполнена. Квитанция "+receipt.id());
            case "NO_CHANGE" -> throw new IllegalArgumentException("Для покупки нужна точная сумма монет.");
            case "NO_SPACE" -> throw new IllegalArgumentException("Освободите место в инвентаре.");
            case "HELD" -> throw new IllegalStateException("Продажа приостановлена до сверки операции.");
            default -> throw new IllegalArgumentException("Предложение недоступно. Запросите у фермера новый остаток.");
        };
    }

    @FunctionalInterface private interface Operation { Component run(ServerPlayer player); }
    private static int run(CommandContext<CommandSourceStack> c, Operation operation) {
        var source=c.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) return 0;
        try {
            var answer=operation.run(player);
            source.sendSuccess(()->answer,false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            source.sendFailure(Component.literal("Frontier · "+unavailable.getMessage()));
            return 0;
        }
    }
}
