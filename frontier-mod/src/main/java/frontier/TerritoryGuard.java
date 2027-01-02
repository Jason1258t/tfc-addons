package frontier;

import frontier.Territory.Kind;
import frontier.Territory.State;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import static frontier.Territory.require;

/** Land use is additional to the real player's access and to the existing settlement contracts. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class TerritoryGuard {
    private TerritoryGuard() {}

    private static boolean storeAnchor(ServerLevel l,Territory.Parcel existing,BlockPos pos) {
        if (existing==null || existing.kind()!=Kind.STORAGE) return false;
        var town=SettlementRoster.get(l).town(existing.town());
        if (town==null || !town.owner().equals(existing.owner())) return false;
        var state=l.getBlockState(pos);
        var cert=Territory.get(l).certificate(existing.id());
        if (cert!=null && cert.bins().contains(pos)
                && LandReview.warehouseAt(town,pos,WarehouseSupply.block(cert))) return true;
        if (state.is(Blocks.CHEST) && LandReview.warehouseAt(town,pos,"minecraft:chest")
                || state.is(Blocks.BARREL) && LandReview.warehouseAt(town,pos,"minecraft:barrel")) return true;
        if (!(l.getBlockEntity(pos) instanceof ChestBlockEntity chest)) return false;
        return town.privateAccounts.values().stream().anyMatch(a->a.retainsCash()
                && a.employer().equals(existing.owner()) && PrivateEmployment.bound(town,a,pos.asLong(),chest.getPersistentData()));
    }

    static void check(ServerLevel level,Collection<BlockPos> cells,Territory.Parcel existing,LandReview review) {
        check(level,cells,existing,review,null);
    }

    static void check(ServerLevel level,Collection<BlockPos> cells,Territory.Parcel existing,LandReview review,
                      YardLand.Permit yard) {
        check(level,cells,existing,review,yard,null);
    }

    private static void check(ServerLevel level,Collection<BlockPos> cells,Territory.Parcel existing,LandReview review,
                              YardLand.Permit yard,HomeBuild.Order repair) {
        var survey=LandSurvey.get(level);
        var roster=SettlementRoster.get(level);
        var stalls=MarketStallRegistry.get(level);
        var zones=MarketZoneRegistry.get(level);
        roster.mutable();
        boolean project=existing==null || existing.state()==State.RESERVED;
        if (project) LandReview.protect(level,cells,review);
        for (var p:cells) {
            var f=survey.at(p);
            if (f!=null && review==null && (yard==null || yard.found.get(p)!=f))
                throw new IllegalArgumentException("Обнаруженный объект · "+p.toShortString()+" · "+f.describe());
            if (stalls.claimAt(p)!=null || roster.claimed(p.asLong())
                    && !(review!=null && review.warehouseAt(p)) && !storeAnchor(level,existing,p)
                    && !(repair!=null && repair.chest.equals(p)))
                throw new IllegalArgumentException("Занятая точка поселения · "+p.toShortString());
            if (zones.protectedAt(p))
                throw new IllegalArgumentException("Проход рынка · "+p.toShortString());
            if (project && level.getBlockEntity(p) instanceof ChestBlockEntity chest) {
                var data=chest.getPersistentData();
                if (farm(data) || PrivateEmployment.marked(chest) && (review==null || !review.warehouseAt(p)))
                    throw new IllegalArgumentException("Именной сундук · "+p.toShortString());
            }
        }
    }

    private static boolean farm(net.minecraft.nbt.CompoundTag data) {
        return data.contains(SettlementImmigration.OWNER) || data.contains("FrontierFarmWork")
                || data.contains("FrontierFieldOrder") || data.contains("FrontierDairyOrder");
    }

    static ChestBlockEntity warehouse(ServerPlayer actor,SettlementRoster.Town town,BlockPos pos) {
        require(town!=null && actor.getUUID().equals(town.owner()),"Нужен собственник склада");
        var chest=SettlementService.farmChest(actor.serverLevel(),pos,actor);
        var data=chest.getPersistentData();
        require(!farm(data) && (!PrivateEmployment.marked(chest) || PrivateEmployment.title(town,pos.asLong(),data)),
                "Сундук принадлежит другому хозяйству");
        return chest;
    }

    // Historical municipal vacancies also use barrels. They cannot serve as L1 endpoints.
    static boolean barrel(ServerPlayer actor,SettlementRoster.Town town,BlockPos pos) {
        var l=actor.serverLevel();
        if (!l.hasChunkAt(pos) || !l.getBlockState(pos).is(Blocks.BARREL)) return false;
        require(town!=null && actor.getUUID().equals(town.owner())
                && l.getBlockEntity(pos) instanceof BarrelBlockEntity be && !be.isRemoved() && be.getLootTable()==null
                && !be.components().has(DataComponents.LOCK) && !be.saveCustomOnly(l.registryAccess()).contains("Lock")
                && !be.getPersistentData().contains(PrivateEmployment.KEY) && !farm(be.getPersistentData())
                && be.canOpen(actor),"Нужна доступная бочка склада");
        return true;
    }

    static void workplace(SettlementService.Context c,BlockPos pos) {
        if (WarehouseSupply.at(c.level(),pos)!=null) {
            WarehouseSupply.connected(c.actor(),c.town().id(),pos);
            return;
        }
        if (barrel(c.actor(),c.town(),pos)) site(c.actor(),c.town().id(),pos,false);
        else storage(c.actor(),c.town().id(),pos,false);
    }

    static void site(ServerPlayer actor,UUID town,BlockPos pos,boolean apply) {
        var l=actor.serverLevel();
        for (var p:List.of(pos.below(),pos,pos.above())) {
            if (!l.hasChunkAt(p) || !l.mayInteract(actor,p) || SowingJob.reserved(l,p))
                throw new IllegalArgumentException("Место недоступно или занято сеялкой · "+p.toShortString());
        }
        if (!CourierAccess.permitted(l,actor,new BlockPos[]{pos.below(),pos,pos.above()}))
            throw new IllegalArgumentException("Нет доступа к площадке склада");
        Territory.get(l).chest(town,actor.getUUID(),pos,apply);
    }

    static void storage(ServerPlayer actor,UUID town,BlockPos pos,boolean apply) {
        var level=actor.serverLevel();
        warehouse(actor,SettlementRoster.get(level).town(town),pos);
        site(actor,town,pos,apply);
    }

    static boolean stores(ServerPlayer actor,CourierAccess.Binding b,boolean apply) {
        try {
            for (var pos:List.of(b.source(),b.receiver())) {
                if (WarehouseSupply.at(actor.serverLevel(),pos)!=null) {
                    if (b.form()!=SettlementResidency.Form.MUNICIPAL) return false;
                    WarehouseSupply.connected(actor,b.town(),pos);
                } else storage(actor,b.town(),pos,apply && pos.equals(b.receiver()));
            }
            return true;
        } catch (IllegalStateException|IllegalArgumentException denied) { return false; }
    }

    static void active(FieldAccess.Plot p,ServerLevel level) {
        if (Territory.get(level).field(p.town(),p.owner(),p.farmer(),List.of(p.soil()),null,false)==null)
            throw new IllegalStateException("Требуется сверка поля · "+p.soil().toShortString());
    }

    /** Validate storage placement, including the supporting block and access above the lid. */
    public static void placement(ServerPlayer actor,BlockPos pos) {
        placement(actor,pos,null);
    }

    private static void placement(ServerPlayer actor,BlockPos pos,HomeBuild.Order repair) {
        var l=actor.serverLevel();
        var land=Territory.get(l);
        var cells=List.of(pos.below(),pos,pos.above());
        require(l.hasChunkAt(pos),"Участок не загружен");
        check(l,cells,null,null,null,repair);
        var building=land.at(pos);
        if (building!=null && building.kind()==Kind.BUILDING && building.cells().containsAll(cells)
                && (YardLand.repair(actor,pos,building) || LandFoundation.fixture(actor,pos,building))) return;
        for (var p:cells) {
            var claim=land.at(p);
            require(claim==null || claim.kind()==Kind.STORAGE && claim.state()==State.ACTIVE
                    && claim.owner().equals(actor.getUUID()) && claim.cells().containsAll(cells),
                    "Земля занята · "+p.toShortString());
        }
    }

    /** Check the placed state, not the current hand. One use can change several blocks.
     * Keep tilling, mulch, irrigation and soil repair independent of an allow-list of farm tools. */
    private static boolean conflictsWithField(ServerLevel level,Territory.Parcel field,BlockPos pos,BlockState state) {
        var block=state.getBlock();
        if (state.isAir() || block instanceof CropBlock || state.is(BlockTags.CROPS)
                || FieldGround.kind(state,"crop") || state.is(Blocks.FARMLAND) || FieldGround.kind(state,"farmland"))
            return false;
        // A container or part of a building may also be sunk into an excavated bed or its subsoil.
        if (block instanceof IrrigationValveBlock || block instanceof ShulkerBoxBlock || block instanceof EnderChestBlock || state.is(Blocks.HOPPER)
                || block instanceof BedBlock || block instanceof DoorBlock
                || state.hasBlockEntity() && level.getBlockEntity(pos) instanceof Container) return true;
        // Known structural obstructions in the planting layer. A stone foundation under the soil is valid.
        return field.cells().contains(pos.below()) && !field.cells().contains(pos.above())
                && (state.is(BlockTags.WALLS) || state.is(BlockTags.PLANKS) || state.is(BlockTags.STONE_BRICKS)
                    || state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE));
    }

    private static void placed(ServerPlayer actor,BlockPos pos) {
        var l=actor.serverLevel();
        var state=l.getBlockState(pos);
        var land=Territory.get(l);
        var parcel=land.at(pos);
        if (actor instanceof FakePlayer && HomeBuild.placing(actor,parcel,pos)) return;
        if (parcel!=null && parcel.kind()==Kind.STORAGE && parcel.state()==State.RESERVED) {
            var plan=land.signedWarehouse(parcel);
            if (plan!=null) {
                WarehouseBuildInspection.placement(actor,parcel,plan,pos);
                return;
            }
        }
        if (state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock) {
            placement(actor,pos);
            if (state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
                var other=pos.relative(ChestBlock.getConnectedDirection(state));
                require(l.hasChunkAt(other) && Territory.get(l).at(other)==null,"Нельзя присоединить действующий склад");
                placement(actor,other);
            }
            return;
        }
        // Do not interfere with planting, irrigation, stalls or work on one's own land.
        require(parcel==null || parcel.kind()!=Kind.ROAD && (parcel.owner().equals(actor.getUUID())
                || parcel.kind()==Kind.FIELD && parcel.state()==State.ACTIVE && actor instanceof FakePlayer
                    && FieldWork.adapterId(parcel.operator()).equals(actor.getUUID())),
                "Проход или чужой участок · "+pos.toShortString());
        if (parcel!=null && parcel.kind()==Kind.FIELD)
            require(!conflictsWithField(l,parcel,pos,state),"Здесь поле. Для стройки нужен отдельный указ и расчистка");
        var found=LandSurvey.get(l).at(pos);
        require(found==null || found.use()!=LandSurvey.Use.ROAD,"Общий проход · "+pos.toShortString());
    }

    @SubscribeEvent public static void place(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer actor) || event.getLevel()!=actor.serverLevel()) return;
        try {
            if (event instanceof BlockEvent.EntityMultiPlaceEvent multi) {
                for (var snapshot:multi.getReplacedBlockSnapshots()) placed(actor,snapshot.getPos());
            } else {
                var pos=event.getPos();
                var level=actor.serverLevel();
                var repair=level.getBlockState(pos).is(Blocks.CHEST) && event.getBlockSnapshot().getState().isAir()
                        ?HomeRepair.active(Territory.get(level),pos):null;
                if (repair==null) placed(actor,pos);
                else {
                    // Only the exact origin vacancy is allowed to overlap this one fresh placement.
                    placement(actor,pos,repair);
                    HomeRepair.placed(actor,repair);
                }
            }
        } catch (IllegalStateException|IllegalArgumentException denied) {
            event.setCanceled(true);
            // CommonHooks restores the stack before EntityPlaceEvent. The server sees
            // no inventory delta, but the client may have predicted using its last item.
            if (!(actor instanceof FakePlayer) && !actor.isCreative()) {
                var inventory=actor.getInventory();
                for (int slot:new int[]{inventory.selected,Inventory.SLOT_OFFHAND})
                    actor.connection.send(new ClientboundContainerSetSlotPacket(
                            ClientboundContainerSetSlotPacket.PLAYER_INVENTORY,0,slot,inventory.getItem(slot)));
            }
            actor.displayClientMessage(Component.literal(denied.getMessage()),true);
        }
    }
}
