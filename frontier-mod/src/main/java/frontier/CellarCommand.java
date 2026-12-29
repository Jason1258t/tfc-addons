package frontier;

import frontier.SettlementService.Context;
import java.lang.reflect.Method;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import static frontier.Territory.require;

/** Inspect one aimed-at shelf. Only an absent tracker entry permits native room discovery. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class CellarCommand {
    private static final String HARD="com.yukimods.firmalifehardcore.";
    static final String HINT="Осмотр полки · Shift + ПКМ с обычной бумагой в основной руке. Вторую руку освободите";
    private static final String AIM="Подойдите к полке для еды Firmalife и наведите на неё прицел. "+HINT;
    private static final String DENIED="Нужен доступ владельца ко всему помещению внутри границы поселения";
    private static final String CHANGED="Контур погреба изменился или не загружен. Проверьте замкнутость и повторите осмотр";
    private static final String UNAVAILABLE="Не удалось проверить погреб. Проверьте загрузку и совместимость Firmalife";
    private CellarCommand() {}

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        for (String command:List.of("frontier-cellar","фронтир-погреб"))
            event.getDispatcher().register(Commands.literal(command)
                    .executes(c->send(c.getSource().getPlayerOrException(),null)));
    }

    @SubscribeEvent(priority=EventPriority.LOW)
    public static void paper(PlayerInteractEvent.RightClickBlock event) {
        var actor=event.getEntity();
        var held=event.getItemStack();
        if (event.getHand()!=InteractionHand.MAIN_HAND || !actor.isShiftKeyDown()
                || event.getUseBlock().isFalse() || event.getUseItem().isFalse()
                || !held.is(Items.PAPER) || !held.getComponentsPatch().isEmpty() || !actor.getOffhandItem().isEmpty()
                || !CellarShelf.supported(event.getLevel(),event.getPos())) return;
        // Consume only the gesture on both sides. A second, empty-hand use could withdraw food.
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (actor instanceof ServerPlayer player) send(player,event.getPos());
    }

    private static int send(ServerPlayer actor,BlockPos clicked) {
        try {
            // A redirected command source must not receive the player's stock report.
            actor.sendSystemMessage(look(actor,clicked));
            return 1;
        } catch (IllegalArgumentException denied) {
            actor.sendSystemMessage(Component.literal(denied.getMessage()==null?UNAVAILABLE:denied.getMessage()));
            return 0;
        }
    }

    static Component look(ServerPlayer actor) {
        return look(actor,null);
    }

    private static Component look(ServerPlayer actor,BlockPos clicked) {
        try {
            var level=actor.serverLevel();
            var feet=actor.blockPosition();
            require(level.getServer().isSameThread() && actor.isAlive() && actor.mayBuild() && !actor.isSpectator()
                    && level.hasChunksAt(feet.offset(-6,0,-6),feet.offset(6,0,6)),AIM);
            var hit=actor.pick(Math.min(6,actor.blockInteractionRange()),1,false);
            if (!(hit instanceof BlockHitResult block) || hit.getType()!=HitResult.Type.BLOCK)
                throw new IllegalArgumentException(AIM);
            var p=block.getBlockPos();
            require(clicked==null || clicked.equals(p),AIM);
            require(level.hasChunkAt(p) && level.mayInteract(actor,p)
                    && CourierAccess.permitted(level,actor,new BlockPos[]{p}),DENIED);
            var shelf=CellarShelf.at(level,p);
            require(shelf!=null,AIM);
            var c=owner(actor,p);
            access(c,Set.of(p));
            return inspect(c,shelf);
        } catch (IllegalArgumentException denied) {
            throw denied;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            throw new IllegalArgumentException(UNAVAILABLE,incompatible);
        }
    }

    static void servingShelf(ServerPlayer actor,java.util.UUID town,BlockPos pos) {
        var c=owner(actor,pos);
        require(c.town().id().equals(town) && actor.distanceToSqr(pos.getCenter())<=36,DENIED);
        access(c,Set.of(pos));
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

    private record Room(BlockPos seed,Set<BlockPos> inside,Set<BlockPos> walls,Set<BlockPos> shelves,Set<BlockPos> obstacles,
                        Set<BlockPos> greenhouse,float resistance,float canopy) {
        @SuppressWarnings("unchecked")
        private static Set<BlockPos> positions(Object room,String name) throws ReflectiveOperationException {
            return Set.copyOf((Set<BlockPos>)room.getClass().getField(name).get(room));
        }
        static Room read(Object room) throws ReflectiveOperationException {
            return new Room((BlockPos)room.getClass().getField("seedPos").get(room),
                    positions(room,"interiorPositions"),positions(room,"wallPositions"),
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

    // The detector checks loaded cells, but hasDoubleDoor reads one block beyond the wall.
    // detectAll also tries seeds one block from the target. Never supply a chunk ticket here.
    private static void loaded(ServerLevel level,BlockPos origin) throws ReflectiveOperationException {
        var config=Class.forName(HARD+"config.FirmaLifeHardCoreConfig").getField("SERVER").get(null);
        var limit=(ModConfigSpec.IntValue)config.getClass().getField("maxHorizontalSpan").get(config);
        int span=limit.getAsInt();
        require(span>=3 && span<=64,UNAVAILABLE);
        int radius=span+2;
        for (int x=(origin.getX()-radius)>>4;x<=(origin.getX()+radius)>>4;x++)
            for (int z=(origin.getZ()-radius)>>4;z<=(origin.getZ()+radius)>>4;z++)
                require(level.getChunkSource().getChunkNow(x,z)!=null,
                        "Дождитесь загрузки соседних чанков и повторите осмотр погреба");
    }

    // Firmalife chooses its climate seed from interior air, separately from the receiver positions.
    // Re-detect from that seed and compare the full room, including the detector's choice of seed.
    private static void verify(ServerLevel level,Room room) throws ReflectiveOperationException {
        require(room.seed!=null && room.inside.contains(room.seed),CHANGED);
        loaded(level,room.seed);
        var scan=Class.forName(HARD+"util.CellarDetector").getMethod("detectFromSeed",Level.class,BlockPos.class)
                .invoke(null,level,room.seed);
        var live=scan.getClass().getField("space").get(scan);
        require(!scan.getClass().getField("interrupted").getBoolean(scan) && live!=null
                && live.getClass().getField("valid").getBoolean(live) && room.equals(Room.read(live)),CHANGED);
        require(!(boolean)live.getClass().getMethod("isGreenhouse").invoke(live),"Распознана теплица, а не погреб");
    }

    private static Object discover(Context c,BlockPos p,Object tracker,Method query) throws ReflectiveOperationException {
        var level=c.level();
        loaded(level,p);
        // forceRecalc broadcasts to every room returned by detectAll. Preflight that exact set.
        var rooms=(List<?>)Class.forName(HARD+"util.CellarDetector").getMethod("detectAll",Level.class,BlockPos.class)
                .invoke(null,level,p);
        require(!rooms.isEmpty(),"Погреб не распознан. Проверьте пол, стены, дверь и перекрытие");
        require(rooms.size()==1,"У полки несколько помещений. Разделите их перед осмотром");
        var candidate=rooms.getFirst();
        var room=Room.read(candidate);
        var cells=room.cells();
        require(cells.size()<=Territory.MAX_CELLS && room.shelves.contains(p),DENIED);
        access(c,cells);
        require(!(boolean)candidate.getClass().getMethod("isGreenhouse").invoke(candidate)
                && room.greenhouse.isEmpty(),"Отделите погреб от теплицы");
        for (var receiver:room.shelves) require(CellarShelf.at(level,receiver)!=null,
                "Для повторного распознавания погреба подходят только полки для еды Firmalife");
        var wall=tracker.getClass().getMethod("isInAnyWall",BlockPos.class);
        for (var cell:cells) {
            require(query.invoke(tracker,cell)==null && (room.walls.contains(cell) || !(boolean)wall.invoke(tracker,cell)),
                    "Контур пересекается с учтённым помещением. Проверьте перегородки");
        }
        verify(level,room);
        tracker.getClass().getMethod("forceRecalc",BlockPos.class,ServerLevel.class).invoke(tracker,p,level);
        var restored=query.invoke(tracker,p);
        require(restored!=null && room.equals(Room.read(restored)),
                "Firmalife не подтвердила контур. Проверьте погреб и повторите осмотр");
        return restored;
    }

    private static Component inspect(Context c,BlockEntity shelf) throws ReflectiveOperationException {
        var level=c.level();
        var p=shelf.getBlockPos();
        var tracker=Class.forName(HARD+"attachment.CellarAttachment").getMethod("get",ServerLevel.class).invoke(null,level);
        require(tracker!=null,UNAVAILABLE);
        var query=tracker.getClass().getMethod("query",BlockPos.class);
        var current=query.invoke(tracker,p);
        boolean restored=current==null;
        if (restored) current=discover(c,p,tracker,query);
        require(current!=null && current.getClass().getField("valid").getBoolean(current),
                "Погреб пока не распознан. Проверьте пол, стены, дверь и перекрытие");
        var room=Room.read(current);
        var cells=room.cells();
        require(cells.size()<=Territory.MAX_CELLS && room.shelves.contains(p) && CellarShelf.at(level,p)==shelf,DENIED);
        access(c,cells);
        verify(level,room);
        float temp=(float)current.getClass().getMethod("getEffectiveTemperature",Level.class).invoke(current,level);
        require(Float.isFinite(temp),UNAVAILABLE);
        boolean active=(boolean)shelf.getClass().getMethod("isClimateValid").invoke(shelf);
        int tier=(int)Class.forName(HARD+"util.CellarTierAccessor").getMethod("firmalifehardcore$getCellarTier").invoke(shelf);
        var title=Component.literal((restored?"Firmalife распознала погреб.\n":"")
                +"Погреб II · свободных клеток "+room.inside.size()+" · "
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
