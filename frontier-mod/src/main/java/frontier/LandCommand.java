package frontier;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import frontier.Territory.Parcel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.Territory.require;

/** The decree protects a plot throughout manual work. No command destroys blocks or awards refunds. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class LandCommand {
    private LandCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var core=Commands.argument("core",BlockPosArgument.blockPos());
        core.then(Commands.literal("found").then(Commands.argument("first",BlockPosArgument.blockPos())
                .then(Commands.argument("last",BlockPosArgument.blockPos()).executes(c->run(c,"found")))));
        core.then(Commands.literal("inspect").then(Commands.argument("pos",BlockPosArgument.blockPos())
                .executes(c->run(c,"inspect"))));
        core.then(Commands.literal("road").then(Commands.argument("first",BlockPosArgument.blockPos())
                .then(Commands.argument("last",BlockPosArgument.blockPos()).executes(c->run(c,"road")))));
        core.then(Commands.literal("warehouse").then(Commands.argument("pos",BlockPosArgument.blockPos())
                .executes(c->run(c,"warehouse"))));
        core.then(Commands.literal("pending").executes(c->run(c,"pending")));
        core.then(Commands.literal("reconcile").then(Commands.argument("farmer",UuidArgument.uuid())
                .then(Commands.argument("order",UuidArgument.uuid()).executes(c->run(c,"reconcile")))));
        core.then(Commands.literal("delegate").then(Commands.argument("id",UuidArgument.uuid())
                .then(Commands.argument("player",UuidArgument.uuid()).executes(c->run(c,"delegate")))));
        for (String action:List.of("demolish","finish","cancel","revoke"))
            core.then(Commands.literal(action).then(Commands.argument("id",UuidArgument.uuid())
                    .executes(c->run(c,action))));
        event.getDispatcher().register(Commands.literal("frontier-land").then(core));
    }

    private static int run(CommandContext<CommandSourceStack> c,String action) throws CommandSyntaxException {
        var source=c.getSource();
        var actor=source.getPlayerOrException();
        var core=BlockPosArgument.getBlockPos(c,"core");
        try {
            String result;
            if (action.equals("found")) {
                result=found(actor,core,BlockPosArgument.getBlockPos(c,"first"),BlockPosArgument.getBlockPos(c,"last"));
            } else if (action.equals("inspect")) {
                result=inspect(actor,core,BlockPosArgument.getBlockPos(c,"pos"));
            } else if (action.equals("road")) {
                result="Защищён общий проход "+LandReview.road(actor,core,BlockPosArgument.getBlockPos(c,"first"),
                        BlockPosArgument.getBlockPos(c,"last"));
            } else if (action.equals("warehouse")) {
                result="Подтверждён прежний склад "+LandReview.warehouse(actor,core,BlockPosArgument.getBlockPos(c,"pos"));
            } else if (action.equals("pending")) {
                var sites=LandReview.pending(actor,core);
                for (var s:sites) source.sendSuccess(()->Component.literal("Фермер "+s.farmer()+" · поручение "+s.order()
                        +" · грядок "+s.beds().size()+" · "+s.beds().getFirst().toShortString()
                        +(s.outlet()==null?"":" · водозабор "+s.outlet().toShortString())),false);
                result="Поручений для сверки · "+sites.size();
            } else if (action.equals("reconcile")) {
                result="Подтверждено прежнее поле "+LandReview.reconcile(actor,core,UuidArgument.getUuid(c,"farmer"),
                        UuidArgument.getUuid(c,"order"));
            } else {
                UUID id=UuidArgument.getUuid(c,"id");
                result=switch (action) {
                    case "demolish" -> "Указ "+demolish(actor,core,id)+". После ручной расчистки подтвердите освобождение.";
                    case "finish" -> { finish(actor,core,id); yield "Поле освобождено. Проверьте проект заново."; }
                    case "cancel" -> { cancel(actor,core,id); yield "Указ отменён. Земля остаётся полем."; }
                    case "delegate","revoke" -> {
                        var land=Territory.get(actor.serverLevel());
                        Parcel p=land.parcel(id);
                        authorize(actor,core,p);
                        land.delegate(id,actor.getUUID(),action.equals("revoke")?null:UuidArgument.getUuid(c,"player"));
                        yield "Полномочия обновлены.";
                    }
                    default -> throw new IllegalArgumentException("Неизвестное действие");
                };
            }
            source.sendSuccess(()->Component.literal(result),false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException denied) {
            source.sendFailure(Component.literal("Земля недоступна. "+denied.getMessage()));
            return 0;
        }
    }

    public static String found(ServerPlayer actor,BlockPos core,BlockPos a,BlockPos b) {
        return firstBoundary(actor,core,a,b,true);
    }
    static String firstBoundary(ServerPlayer actor,BlockPos core,BlockPos a,BlockPos b,boolean apply) {
        var c=LandFoundation.context(actor,core);
        require(c.town().owner().equals(actor.getUUID()) && actor.isAlive() && actor.mayBuild(),
                "Нужен владелец поселения");
        BlockPos first=new BlockPos(Math.min(a.getX(),b.getX()),core.getY(),Math.min(a.getZ(),b.getZ()));
        BlockPos last=new BlockPos(Math.max(a.getX(),b.getX()),core.getY(),Math.max(a.getZ(),b.getZ()));
        long width=1L+last.getX()-first.getX(), depth=1L+last.getZ()-first.getZ();
        require(width<=Territory.FIRST_LIMIT && depth<=Territory.FIRST_LIMIT && width*depth<=Territory.FIRST_LIMIT,
                "Превышен предел первой территории");
        var market=c.core().marketZone();
        require(first.getX()<=core.getX() && core.getX()<=last.getX() && first.getZ()<=core.getZ() && core.getZ()<=last.getZ()
                && (market==null || first.getX()<=market.minX() && first.getZ()<=market.minZ()
                && last.getX()>=market.maxX() && last.getZ()>=market.maxZ()),"Включите ядро и рынок в границы");
        LandFoundation.checkPost(c,first,last);
        var points=new ArrayList<BlockPos>();
        for (var pos:BlockPos.betweenClosed(first,last)) {
            require(c.level().hasChunkAt(pos) && c.level().getWorldBorder().isWithinBounds(pos)
                    && c.level().mayInteract(actor,pos),"Нет доступа "+pos.toShortString());
            points.add(pos.immutable());
        }
        require(CourierAccess.permitted(c.level(),actor,points.toArray(BlockPos[]::new)),"Участок закрыт приватом");
        var land=Territory.get(c.level());
        UUID town=c.town().id();
        if (!apply) {
            int count=LandSurvey.preview(c,first.below(7),last.above(8)).size();
            return "Площадь "+(width*depth)+" · объектов "+count+". Бесплатно. Земля ещё не занята";
        }
        int found=LandSurvey.scan(c,first.below(7),last.above(8),true).size();
        return "Граница утверждена. Площадь "+land.area(town)+" блоков. Объектов для сверки · "+found;
    }

    private static String inspect(ServerPlayer actor,BlockPos core,BlockPos pos) {
        var land=Territory.get(actor.serverLevel());
        var p=land.at(pos);
        if (p==null) {
            var town=SettlementService.context(actor,core,false).town();
            require(town.owner().equals(actor.getUUID()),"Чужое поселение");
            var finding=LandSurvey.get(actor.serverLevel()).at(pos);
            if (finding!=null && finding.town().equals(town.id())) return "Обнаружено · "+finding.describe();
            if (SettlementRoster.get(actor.serverLevel()).claimed(pos.asLong())
                    || MarketZoneRegistry.get(actor.serverLevel()).protectedAt(pos)
                    || MarketStallRegistry.get(actor.serverLevel()).claimAt(pos)!=null)
                return "Занято поселением или рынком";
            return land.inside(town.id(),pos)?"Свободно на карте. Нужна проверка места.":"Вне границы поселения";
        }
        authorize(actor,core,p);
        var state=switch(p.state()) {
            case RESERVED -> "бронь";
            case ACTIVE -> "занято";
            case CLEARING -> "идёт освобождение, указ "+p.order();
        };
        return p.kind().label+" "+p.id()+" · "+state+" · владелец "+p.owner()+" · объём "+p.cells().size()
                +" · редакция "+p.version()+(p.delegate()==null?"":" · представитель "+p.delegate());
    }

    private static void authorize(ServerPlayer actor,BlockPos core,Parcel p) {
        var level=actor.serverLevel();
        var roster=SettlementRoster.get(level);
        var town=roster.town(p.town());
        require(!roster.quarantined() && town!=null && town.core()==core.asLong()
                && actor.isAlive() && !actor.isSpectator() && actor.mayBuild()
                && actor.distanceToSqr(Vec3.atCenterOf(core))<=4096 && level.hasChunkAt(core)
                && level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be
                && town.owner().equals(be.owner()) && p.authorized(actor.getUUID()),
                "Нужны действующие права на объект у ядра поселения");
    }

    private static void idle(ServerLevel level,ServerPlayer actor,Parcel field) {
        require(field.kind()==Territory.Kind.FIELD,"Указ доступен только для поля");
        var fields=FieldLedger.get(level);
        var cells=field.cells();
        // Passing no farmer here checks all sites, including a ready standing instruction for this operator.
        require(!fields.quarantined() && !fields.busy
                && fields.jobs.values().stream().noneMatch(j->!j.plan.done()
                        && j.plan.beds.stream().anyMatch(b->cells.contains(b.plot.soil())))
                && !Earthworks.blocks(level,null,cells::contains)
                && cells.stream().noneMatch(pos->SowingJob.reserved(level,pos)),
                "Сначала завершите полевые работы и остановите уход");
        var roster=SettlementRoster.get(level);
        for (var pos:cells) {
            require(level.hasChunkAt(pos) && level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos)
                    && level.mayInteract(actor,pos) && !roster.claimed(pos.asLong()),
                    "Нет доступа или занята точка "+pos.toShortString());
        }
        require(CourierAccess.permitted(level,actor,cells.toArray(BlockPos[]::new)),"Отозван доступ к земле");
    }

    public static UUID demolish(ServerPlayer actor,BlockPos core,UUID parcel) {
        var level=actor.serverLevel();
        var land=Territory.get(level);
        var p=land.parcel(parcel);
        authorize(actor,core,p);
        idle(level,actor,p);
        return land.begin(parcel,actor.getUUID());
    }

    public static void cancel(ServerPlayer actor,BlockPos core,UUID order) {
        var land=Territory.get(actor.serverLevel());
        authorize(actor,core,land.order(order));
        land.cancel(order,actor.getUUID());
    }

    public static void finish(ServerPlayer actor,BlockPos core,UUID order) {
        var level=actor.serverLevel();
        var land=Territory.get(level);
        var p=land.order(order);
        authorize(actor,core,p);
        idle(level,actor,p);
        // Release only complete three-cell field columns after the player has cleared them.
        // Shared water and neighbouring land are distinct parcels, never part of the decree.
        var cells=p.cells();
        int inspected=0;
        for (var soil:cells) {
            if (!cells.contains(soil.above()) || !cells.contains(soil.below())) continue;
            var ground=level.getBlockState(soil);
            require(level.isEmptyBlock(soil.above()) && (ground.isAir() || FieldGround.terrain(ground))
                    && !ground.hasBlockEntity() && FieldGround.solid(level,soil.below()),
                    "Снимите урожай и восстановите обычный грунт "+soil.toShortString());
            inspected+=3;
        }
        require(inspected==cells.size(),"Нужна сверка границ грядок");
        land.release(order,actor.getUUID());
    }
}
