package frontier;

import frontier.SettlementService.Context;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.Territory.require;

/** Read the aimed-at Firmalife shelf. No room is claimed, created or recalculated by the command. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class CellarCommand {
    private static final String HARD="com.yukimods.firmalifehardcore.";
    private static final String AIM="Подойдите к полке для еды Firmalife и наведите на неё прицел";
    private static final String DENIED="Нужен доступ владельца ко всему помещению внутри границы поселения";
    private static final String UNAVAILABLE="Не удалось проверить погреб. Проверьте загрузку и совместимость Firmalife";
    private CellarCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        for (String command:List.of("frontier-cellar","фронтир-погреб"))
            event.getDispatcher().register(Commands.literal(command).executes(c->{
                var actor=c.getSource().getPlayerOrException();
                try {
                    // A redirected command source must not receive the player's stock report.
                    actor.sendSystemMessage(look(actor));
                    return 1;
                } catch (IllegalArgumentException denied) {
                    actor.sendSystemMessage(Component.literal(denied.getMessage()));
                    return 0;
                }
            }));
    }

    static Component look(ServerPlayer actor) {
        try {
            var level=actor.serverLevel();
            var feet=actor.blockPosition();
            require(level.getServer().isSameThread() && actor.isAlive() && actor.mayBuild() && !actor.isSpectator()
                    && level.hasChunksAt(feet.offset(-6,0,-6),feet.offset(6,0,6)),AIM);
            var hit=actor.pick(Math.min(6,actor.blockInteractionRange()),1,false);
            if (!(hit instanceof BlockHitResult block) || hit.getType()!=HitResult.Type.BLOCK)
                throw new IllegalArgumentException(AIM);
            var p=block.getBlockPos();
            require(level.hasChunkAt(p) && level.mayInteract(actor,p)
                    && CourierAccess.permitted(level,actor,new BlockPos[]{p}),DENIED);
            var shelf=level.getBlockEntity(p);
            require(CellarShelf.isShelf(shelf),AIM);
            var c=owner(actor,p);
            access(c,Set.of(p));
            return inspect(c,shelf);
        } catch (IllegalArgumentException denied) {
            throw denied;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            throw new IllegalArgumentException(UNAVAILABLE,incompatible);
        }
    }

    private static Context owner(ServerPlayer actor,BlockPos pos) {
        var level=actor.serverLevel();
        var id=Territory.get(level).townAt(pos);
        var town=id==null ? null : SettlementRoster.get(level).town(id);
        require(town!=null && actor.getUUID().equals(town.owner()),DENIED);
        var book=BlockPos.of(town.core());
        require(level.hasChunkAt(book) && level.mayInteract(actor,book)
                && CourierAccess.permitted(level,actor,new BlockPos[]{book}),"Нужен доступ к загруженной книге");
        var c=LandFoundation.context(actor,book);
        require(c.town()==town && SettlementService.hiringOpen(c.core()) && YardGrowth.limit(c)==Territory.SECOND_LIMIT,
                "Нужен принятый и исправный двор II. Проверьте пост, рынок и загрузку двора");
        return c;
    }

    private static void access(Context c,Set<BlockPos> cells) {
        var level=c.level();
        var town=c.town().id();
        var land=Territory.get(level);
        var survey=LandSurvey.get(level);
        var market=MarketZoneRegistry.get(level);
        var stalls=MarketStallRegistry.get(level);
        for (var p:cells) {
            require(land.inside(town,p) && level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p)
                    && level.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4)!=null
                    && level.mayInteract(c.actor(),p) && !c.roster().claimed(p.asLong())
                    && !market.protectedAt(p) && stalls.claimAt(p)==null,DENIED);
            var parcel=land.at(p);
            require(parcel==null || parcel.town().equals(town) && parcel.owner().equals(c.actor().getUUID())
                    && parcel.state()==Territory.State.ACTIVE && (parcel.kind()==Territory.Kind.STORAGE
                    || parcel.kind()==Territory.Kind.BUILDING),DENIED);
        }
        require(CourierAccess.permitted(level,c.actor(),cells.toArray(BlockPos[]::new)),DENIED);
        for (var p:cells) {
            var found=survey.at(p);
            require(found==null || found.town().equals(town) && found.reviewed() && found.use()==LandSurvey.Use.STORAGE,
                    "Сверьте назначение обнаруженных объектов в книге земель. Личная собственность остаётся закрытой");
        }
        try { LandReview.protect(level,cells,null); }
        catch (IllegalArgumentException busy) { throw new IllegalArgumentException(DENIED); }
    }

    private record Room(Set<BlockPos> inside,Set<BlockPos> walls,Set<BlockPos> shelves,Set<BlockPos> obstacles,
                        Set<BlockPos> greenhouse,float resistance,float canopy) {
        @SuppressWarnings("unchecked")
        private static Set<BlockPos> positions(Object room,String name) throws ReflectiveOperationException {
            return Set.copyOf((Set<BlockPos>)room.getClass().getField(name).get(room));
        }
        static Room read(Object room) throws ReflectiveOperationException {
            return new Room(positions(room,"interiorPositions"),positions(room,"wallPositions"),
                    positions(room,"cellarReceiverPositions"),positions(room,"obstaclePositions"),
                    positions(room,"greenhouseReceiverPositions"),room.getClass().getField("avgResistance").getFloat(room),
                    room.getClass().getField("canopyRatio").getFloat(room));
        }
        Set<BlockPos> cells() {
            var cells=new HashSet<>(inside);
            cells.addAll(walls);
            cells.addAll(shelves);
            cells.addAll(obstacles);
            cells.addAll(greenhouse);
            return cells;
        }
    }

    private static Component inspect(Context c,BlockEntity shelf) throws ReflectiveOperationException {
        var level=c.level();
        var p=shelf.getBlockPos();
        var tracker=Class.forName(HARD+"attachment.CellarAttachment").getMethod("get",ServerLevel.class).invoke(null,level);
        require(tracker!=null,UNAVAILABLE);
        var current=tracker.getClass().getMethod("query",BlockPos.class).invoke(tracker,p);
        require(current!=null && current.getClass().getField("valid").getBoolean(current),
                "Погреб пока не распознан. Проверьте пол, стены, дверь и перекрытие");
        var room=Room.read(current);
        var cells=room.cells();
        var seed=(BlockPos)current.getClass().getField("seedPos").get(current);
        require(cells.size()<=Territory.MAX_CELLS && room.shelves.contains(p) && cells.contains(seed),DENIED);
        access(c,cells);
        // Use the tracker's own seed: Firmalife samples the outdoor climate at that exact position.
        // detectFromSeed builds a temporary result without scheduling a rescan or broadcasting effects.
        var scan=Class.forName(HARD+"util.CellarDetector").getMethod("detectFromSeed",Level.class,BlockPos.class)
                .invoke(null,level,seed);
        var live=scan.getClass().getField("space").get(scan);
        require(!scan.getClass().getField("interrupted").getBoolean(scan) && live!=null && room.equals(Room.read(live)),
                "Контур погреба изменился или не загружен. Проверьте замкнутость и повторите осмотр");
        require(!(boolean)live.getClass().getMethod("isGreenhouse").invoke(live),"Распознана теплица, а не погреб");
        float temp=(float)current.getClass().getMethod("getEffectiveTemperature",Level.class).invoke(current,level);
        require(Float.isFinite(temp),UNAVAILABLE);
        boolean active=(boolean)shelf.getClass().getMethod("isClimateValid").invoke(shelf);
        int tier=(int)Class.forName(HARD+"util.CellarTierAccessor").getMethod("firmalifehardcore$getCellarTier").invoke(shelf);
        var title=Component.literal("Погреб II · свободных клеток "+room.inside.size()+" · "
                +String.format(Locale.ROOT,"%.1f",temp).replace('.',',')+" °C\n");
        if (active && tier>0) {
            var trait=((Holder<?>)shelf.getClass().getMethod("getFoodTrait").invoke(shelf)).value();
            float decay=(float)trait.getClass().getMethod("getDecayModifier").invoke(trait);
            require(Float.isFinite(decay) && decay>=0,UNAVAILABLE);
            title.append("Полка · ступень "+tier+" · скорость порчи ×"+Float.toString(decay).replace('.',','));
        } else title.append("Полка без эффекта погреба. Проверьте теплоизоляцию и температуру");
        return title.append("\n").append(CellarShelf.describe(c,shelf));
    }
}
