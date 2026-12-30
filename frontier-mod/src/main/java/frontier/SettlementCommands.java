package frontier;
import java.util.UUID;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Lightweight in-game prototype; current player is always checked by SettlementService. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SettlementCommands {
    private SettlementCommands(){}
    @SubscribeEvent public static void register(RegisterCommandsEvent event){
        event.getDispatcher().register(Commands.literal("frontier-settlement").then(Commands.argument("core",BlockPosArgument.blockPos())
            .then(Commands.literal("status").executes(c->run(c,false,s->SettlementService.status(s))))
            .then(Commands.literal("routine")
                .then(Commands.literal("status").executes(c->run(c,false,ResidentRoutines::status)))
                .then(Commands.literal("food").then(Commands.argument("point",BlockPosArgument.blockPos()).executes(c->run(c,true,s->{ResidentRoutines.configure(s,ResidentRoutineData.PointKind.FOOD,BlockPosArgument.getBlockPos(c,"point"));return "Food availability point bound";}))))
                .then(Commands.literal("leisure").then(Commands.argument("point",BlockPosArgument.blockPos()).executes(c->run(c,true,s->{ResidentRoutines.configure(s,ResidentRoutineData.PointKind.LEISURE,BlockPosArgument.getBlockPos(c,"point"));return "Leisure destination bound";}))))
                .then(Commands.literal("clear-food").executes(c->run(c,false,s->{ResidentRoutines.configure(s,ResidentRoutineData.PointKind.FOOD,null);return "Food destination cleared";})))
                .then(Commands.literal("clear-leisure").executes(c->run(c,false,s->{ResidentRoutines.configure(s,ResidentRoutineData.PointKind.LEISURE,null);return "Leisure destination cleared";}))))
            .then(Commands.literal("bed").then(Commands.argument("bed",BlockPosArgument.blockPos()).executes(c->run(c,true,s->{SettlementService.registerHome(s,BlockPosArgument.getBlockPos(c,"bed"));return "Bed registered";}))))
            .then(Commands.literal("remove-bed").then(Commands.argument("bed",BlockPosArgument.blockPos()).executes(c->run(c,false,s->{SettlementService.removeHome(s,BlockPosArgument.getBlockPos(c,"bed"));return "Bed released";}))))
            .then(Commands.literal("treasury").then(Commands.argument("chest",BlockPosArgument.blockPos()).executes(c->run(c,true,s->{SettlementService.bindTreasury(s,BlockPosArgument.getBlockPos(c,"chest"));return "Physical treasury bound";}))))
            .then(Commands.literal("private-place").then(Commands.argument("pos",BlockPosArgument.blockPos()).executes(c->run(c,true,s->{
                PrivateEmployment.placeChest(s,BlockPosArgument.getBlockPos(c,"pos"));return "Именной сундук установлен";}))))
            .then(privateContract("private-sign",PrivatePayroll.ROLE))
            .then(privateContract("private-courier",PrivatePayroll.COURIER))
            .then(Commands.literal("private-status").then(Commands.argument("npc",StringArgumentType.word()).executes(c->run(c,false,s->
                PrivateEmployment.view(s,id(c,"npc")).toString()))))
            .then(Commands.literal("private-repay").then(Commands.argument("npc",StringArgumentType.word()).executes(c->run(c,false,s->
                PrivateEmployment.repay(s,id(c,"npc")).toString()))))
            .then(Commands.literal("private-dismiss").then(Commands.argument("npc",StringArgumentType.word()).executes(c->run(c,false,s->
                PrivateEmployment.dismiss(s,id(c,"npc"))?"Уход подтверждён":"Ожидание подтверждения ухода"))))
            .then(Commands.literal("farmstead").then(Commands.argument("bed",BlockPosArgument.blockPos())
                .then(Commands.argument("chest",BlockPosArgument.blockPos()).executes(c->run(c,true,s->
                    "Хозяйство зарезервировано "+SettlementService.approveFarm(s,BlockPosArgument.getBlockPos(c,"bed"),BlockPosArgument.getBlockPos(c,"chest")))))))
            .then(Commands.literal("cancel-farm").then(Commands.argument("npc",StringArgumentType.word()).executes(c->run(c,false,s->{
                SettlementService.cancelFarm(s,id(c,"npc"));return "Согласие на заселение отозвано";}))))
            .then(Commands.literal("vacancy").then(Commands.argument("role",StringArgumentType.word()).suggests((c,b)->net.minecraft.commands.SharedSuggestionProvider.suggest(SettlementRoles.get().labels().keySet(),b)).then(Commands.argument("bed",BlockPosArgument.blockPos()).then(Commands.argument("work",BlockPosArgument.blockPos()).executes(c->run(c,true,s->"Vacancy "+SettlementService.vacancy(s,StringArgumentType.getString(c,"role"),BlockPosArgument.getBlockPos(c,"bed"),BlockPosArgument.getBlockPos(c,"work")).id()))))))
            .then(Commands.literal("invite").then(Commands.argument("vacancy",StringArgumentType.word()).executes(c->run(c,true,s->"Applicant "+SettlementService.invite(s,id(c,"vacancy"))))))
            .then(Commands.literal("hire").then(Commands.argument("npc",StringArgumentType.word()).executes(c->run(c,true,s->{SettlementService.hire(s,id(c,"npc"));return "Resident hired; wage is debited each game day from the treasury";}))))
            .then(Commands.literal("payroll").executes(c->run(c,false,SettlementService::payrollStatus)))
            .then(Commands.literal("payroll-resolve").executes(c->run(c,false,SettlementService::resolvePayroll)))
            .then(Commands.literal("move").then(Commands.argument("vacancy",StringArgumentType.word()).then(Commands.argument("bed",BlockPosArgument.blockPos()).executes(c->run(c,false,s->{SettlementService.move(s,id(c,"vacancy"),BlockPosArgument.getBlockPos(c,"bed"));return "Home changed";})))))
            .then(Commands.literal("dismiss").then(Commands.argument("npc",StringArgumentType.word()).executes(c->run(c,false,s->SettlementService.dismiss(s,id(c,"npc"))?"Resident departure confirmed":"Departure pending; registration held"))))
            .then(Commands.literal("close").then(Commands.argument("vacancy",StringArgumentType.word()).executes(c->run(c,false,s->{SettlementService.closeVacancy(s,id(c,"vacancy"));return "Vacancy closed";}))))
        ));
    }
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> privateContract(String command,String role) {
        return Commands.literal(command).then(Commands.argument("bed",BlockPosArgument.blockPos())
                .then(Commands.argument("work",BlockPosArgument.blockPos()).then(Commands.argument("cash",BlockPosArgument.blockPos())
                    .executes(c->run(c,true,s->SettlementRoles.get().labels().get(role)+", 1 spur за 375 тиков работы: "+
                        PrivateEmployment.sign(s,BlockPosArgument.getBlockPos(c,"bed"),BlockPosArgument.getBlockPos(c,"work"),
                                BlockPosArgument.getBlockPos(c,"cash"),role))))));
    }
    private static UUID id(CommandContext<CommandSourceStack> c,String key){return UUID.fromString(StringArgumentType.getString(c,key));}
    @FunctionalInterface private interface Operation {String execute(SettlementService.Context c);}
    private static int run(CommandContext<CommandSourceStack> c,boolean gate,Operation operation){try{var actor=c.getSource().getPlayerOrException();var state=SettlementService.context(actor,BlockPosArgument.getBlockPos(c,"core"),gate);String message=operation.execute(state);c.getSource().sendSuccess(()->Component.literal(message),false);return 1;}catch(Exception error){c.getSource().sendFailure(Component.literal("Frontier: "+error.getMessage()));return 0;}}
}
