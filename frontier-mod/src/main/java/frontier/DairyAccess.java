package frontier;

import java.util.UUID;
import frontier.SettlementService.Context;
import static frontier.Territory.require;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/** Re-resolve the exact employment and live endpoints. Never keep entity references across ticks. */
record DairyAccess(Entity npc, Entity cow, ChestBlockEntity chest, BlockEntity barrel) {
    record Binding(UUID order, UUID town, UUID owner, BlockPos core, UUID vacancy, UUID worker,
                   BlockPos work, UUID animal, BlockPos receiver) {}

    static boolean site(Context c, BlockPos p) {
        var l = c.level();
        var land = Territory.get(l);
        if (!c.town().owner().equals(c.actor().getUUID()) || !c.actor().isAlive() || c.actor().isSpectator()
                || !c.actor().mayBuild() || c.actor().level()!=l || !l.isInWorldBounds(p)
                || !l.getWorldBorder().isWithinBounds(p) || !p.closerThan(BlockPos.of(c.town().core()),64)
                || !l.hasChunkAt(p) || !l.mayInteract(c.actor(),p) || !land.inside(c.town().id(),p)) return false;
        for (var cell : new BlockPos[]{p.below(),p,p.above()}) {
            var title = land.at(cell);
            if (title!=null && (!title.town().equals(c.town().id()) || !title.owner().equals(c.town().owner())
                    || !title.operator().equals(c.town().owner()) || title.kind()!=Territory.Kind.BUILDING
                    || title.state()!=Territory.State.ACTIVE) || SowingJob.reserved(l,cell)
                    || MarketStallRegistry.get(l).claimAt(cell)!=null || MarketZoneRegistry.get(l).protectedAt(cell)) return false;
        }
        return true;
    }

    private static boolean dedicated(Context c, BlockPos p) {
        var routines = ResidentRoutineData.get(c.level());
        if (routines.quarantined() || CourierJob.book(c.level()).occupied(p) || WarehouseSupply.at(c.level(),p)!=null)
            return false;
        for (var town : c.roster().towns()) {
            var places = routines.places(town.core(),town.owner());
            if (places.food()!=null && places.food().pos()==p.asLong()
                    || places.leisure()!=null && places.leisure().pos()==p.asLong()) return false;
        }
        return true;
    }

    static ChestBlockEntity station(Context c, BlockPos p) {
        require(site(c,p) && dedicated(c,p) && permissions(c.level(),c.actor(),null,null,p),
                "Выберите свободный рабочий сундук на доступной земле поселения");
        if (c.roster().claimed(p.asLong())) require(c.town().vacancies().stream().anyMatch(v->v.work()==p.asLong()
                && ("husbandry".equals(v.role()) || "cheesemaker".equals(v.role()))),"Сундук уже занят");
        var chest = SettlementService.farmChest(c.level(),p,c.actor());
        var tag = chest.getPersistentData();
        require(!PrivateEmployment.marked(chest) && !tag.contains(SettlementImmigration.OWNER)
                && !tag.contains("FrontierFarmWork") && !tag.contains("FrontierFieldOrder"),
                "Сундук принадлежит другому хозяйству");
        return chest;
    }

    static boolean receiver(Context c, BlockPos p) {
        return site(c,p) && !c.roster().claimed(p.asLong()) && dedicated(c,p)
                && permissions(c.level(),c.actor(),null,null,p)
                && c.level().getBlockEntity(p)!=null && BuiltInRegistries.BLOCK.getKey(c.level().getBlockState(p).getBlock())
                        .toString().equals("tfc:wood/barrel/oak");
    }

    static boolean visible(Context c, Entity cow) {
        return DairyTfc.cow(cow) && cow.level()==c.level() && c.level().getEntity(cow.getUUID())==cow
                && site(c,cow.blockPosition()) && permissions(c.level(),c.actor(),null,cow);
    }

    static DairyPens.Pen pen(Context c,Entity cow) {
        if (!DairyTfc.cow(cow)) return null;
        for (var pen:DairyPens.get(c.level()).owned(c)) if (pen.permits(c,cow)) return pen;
        return null;
    }

    static boolean permitted(ServerLevel level, Binding b) {
        var roster = SettlementRoster.get(level);
        var payroll = SettlementPayroll.get(level);
        if (roster.quarantined() || payroll.quarantined() || payroll.held(b.core.asLong())
                || ResidentRoutineData.get(level).quarantined()) return false;
        var town = roster.town(b.town);
        if (town == null || town.core() != b.core.asLong() || !town.owner().equals(b.owner)
                || !level.hasChunkAt(b.core) || !(level.getBlockEntity(b.core) instanceof FactoriaCoreBlockEntity core)
                || !b.owner.equals(core.owner()) || !core.isFormed()) return false;
        var resident = town.resident(b.worker);
        var vacancy = town.vacancy(b.vacancy);
        var account = payroll.account(b.worker);
        return resident != null && resident.phase() == SettlementRoster.Phase.HIRED
                && resident.missingSince() == -1 && resident.vacancy().equals(b.vacancy) && vacancy != null && vacancy.role().equals("husbandry")
                && vacancy.work() == b.work.asLong() && vacancy.workBlock().equals("minecraft:chest")
                && SettlementService.available(level,vacancy)
                && account != null && account.core() == town.core() && account.status() == SettlementPayroll.Status.OPEN
                && account.reason() == SettlementPayroll.Reason.NONE;
    }

    static DairyAccess check(ServerLevel level, Binding b, ServerPlayer owner) {
        return check(level,b,owner,true);
    }

    static DairyAccess check(ServerLevel level,Binding b,ServerPlayer owner,boolean needCow) {
        return check(level,b,owner,needCow,false);
    }

    static DairyAccess check(ServerLevel level,Binding b,ServerPlayer owner,boolean needCow,boolean emptyRecall) {
        if (emptyRecall && needCow) return null;
        if (!permitted(level, b) || owner == null || !owner.getUUID().equals(b.owner) || !owner.isAlive()
                || owner.isSpectator() || !owner.mayBuild() || owner.level() != level
                || owner.distanceToSqr(Vec3.atCenterOf(b.core)) > 64*64) return null;
        var identity = new VisitorIdentity(b.worker, b.owner, level.dimension().location().toString(), b.core);
        var found = EasyNpcBridge.find(b.worker, level);
        if (!found.ok() || found.handle() == null || !EasyNpcBridge.owned(identity, level, found.handle())) return null;
        Entity npc = EasyNpcBridge.entity(found.handle());
        Entity cow = needCow?level.getEntity(b.animal):null;
        if (npc == null || !npc.isAlive() || !npc.getUUID().equals(b.worker) || needCow && !DairyTfc.cow(cow)) return null;
        for (var p : new BlockPos[]{b.work, emptyRecall?b.work:b.receiver, needCow?cow.blockPosition():b.work, npc.blockPosition()}) {
            if (!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p) || !p.closerThan(b.core, 64)
                    || !level.mayInteract(owner, p)) return null;
        }
        var state = level.getBlockState(b.work);
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                || !(level.getBlockEntity(b.work) instanceof ChestBlockEntity chest)
                || chest.getLootTable() != null || chest.collectComponents().has(net.minecraft.core.component.DataComponents.LOCK)
                || !chest.canOpen(owner) || ChestBlock.isChestBlockedAt(level, b.work)) return null;
        if (emptyRecall) return permissions(level,owner,npc,null,b.work)?new DairyAccess(npc,null,chest,null):null;
        for (var town : SettlementRoster.get(level).towns()) {
            for (var v : town.vacancies()) if (v.work() == b.receiver.asLong()) return null;
        }
        var barrel = level.getBlockEntity(b.receiver);
        if (barrel instanceof MilkVat vat) {
            var sections=vat.sections();
            if (!vat.owner().equals(b.owner) || !sections.contains(b.receiver)
                    || !permissions(level,owner,npc,null,sections.toArray(BlockPos[]::new))) return null;
        } else if (barrel == null || !BuiltInRegistries.BLOCK.getKey(barrel.getBlockState().getBlock()).toString()
                .equals("tfc:wood/barrel/oak")) return null;
        if (!permissions(level, owner, npc, cow, b.work, b.receiver)) return null;
        return new DairyAccess(npc, cow, chest, barrel);
    }

    // A team claim requires both its actual owner and independent FTB approval for the adapter.
    static boolean permissions(ServerLevel level, ServerPlayer owner, Entity npc, Entity cow, BlockPos... blocks) {
        if (!ModList.get().isLoaded("ftbchunks")) return true;
        try {
            String prefix = "dev.ftb.mods.ftbchunks.api.";
            Object api = Class.forName(prefix+"FTBChunksAPI").getMethod("api").invoke(null);
            var type = Class.forName(prefix+"FTBChunksAPI$API");
            if (!(boolean) type.getMethod("isManagerLoaded").invoke(api)) return false;
            Object manager = type.getMethod("getManager").invoke(api);
            var key = Class.forName("dev.ftb.mods.ftblibrary.math.ChunkDimPos");
            var managerType = Class.forName(prefix+"ClaimedChunkManager");
            var policy = Class.forName(prefix+"Protection");
            var denied = managerType.getMethod("shouldPreventInteraction", Entity.class, InteractionHand.class,
                    BlockPos.class, policy, Entity.class);
            var positions = new java.util.ArrayList<>(java.util.List.of(blocks));
            if (cow!=null) positions.add(cow.blockPosition());
            if (npc!=null) positions.add(npc.blockPosition());
            for (var pos : positions) {
                Object claim = managerType.getMethod("getChunk", key).invoke(manager,
                        key.getConstructor(Level.class, BlockPos.class).newInstance(level, pos));
                if (claim != null) {
                    var data = Class.forName(prefix+"ClaimedChunk").getMethod("getTeamData").invoke(claim);
                    var team = Class.forName(prefix+"ChunkTeamData").getMethod("getTeam").invoke(data);
                    var id = Class.forName("dev.ftb.mods.ftbteams.api.Team").getMethod("getOwner").invoke(team);
                    if (!owner.getUUID().equals(id)) return false;
                }
            }
            var actors = npc==null ? new ServerPlayer[]{owner}
                    : new ServerPlayer[]{owner,DairyTfc.adapter(level,npc)};
            for (var actor : actors) {
                for (var pos : blocks) if ((boolean) denied.invoke(manager,actor,InteractionHand.MAIN_HAND,pos,
                        policy.getField("INTERACT_BLOCK").get(null),null)) return false;
                if (cow!=null && (boolean) denied.invoke(manager, actor, InteractionHand.MAIN_HAND, cow.blockPosition(),
                        policy.getField("INTERACT_ENTITY").get(null), cow)) return false;
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            throw new IllegalStateException("FTB Chunks access unavailable", incompatible);
        }
    }
}
