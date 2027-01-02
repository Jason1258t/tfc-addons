package frontier;

import frontier.MilkRoute.Access;
import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import static frontier.MilkRoute.*;
import static frontier.Territory.require;

/** The original barrels travel with the maker or on the cart. A receipt is never an item source. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MilkRun extends SettlementData {
    enum Phase { PICKUP, DRAW, WALK, HAUL, BACK, RETURN, DONE, CANCELLED, HELD }
    static final int LIMIT=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES;
    private static final String MARK="FrontierMilkRun", STEP="FrontierMilkStep";
    final Map<UUID,Trip> workers=new LinkedHashMap<>();
    final Map<BlockPos,MilkParking> stands=new LinkedHashMap<>();
    private final HolderLookup.Provider lookup;
    MilkRun(HolderLookup.Provider lookup) {this.lookup=lookup;}

    static MilkRun get(ServerLevel l) {
        return get(l,"frontier_milk_transport",()->new MilkRun(l.registryAccess()),MilkRun::load);
    }
    static Trip active(ServerLevel l,UUID worker) {
        var book=get(l);
        var t=book.workers.get(worker);
        return book.quarantined() || t==null || t.finished()?null:t;
    }
    static boolean busy(ServerLevel l,UUID worker) {
        return get(l).quarantined() || active(l,worker)!=null;
    }
    static boolean occupied(ServerLevel l,BlockPos pos) {
        var book=get(l);
        return book.quarantined() || book.workers.values().stream().anyMatch(t->!t.finished() && t.route.uses(pos));
    }

    static void unpark(ServerPlayer player,Entity wagon) {
        var l=player.serverLevel();
        if (!player.isShiftKeyDown() || !player.getMainHandItem().isEmpty() || wagon.level()!=l
                || !l.getServer().isSameThread() || player.distanceToSqr(wagon)>9) return;
        var book=get(l);
        if (book.quarantined()) return;
        var parking=book.stands.values().stream().filter(p->p.cart().plan().cart().equals(wagon.getUUID()))
                .findFirst().orElse(null);
        if (parking==null || !parking.cart().plan().owner().equals(player.getUUID())) return;
        try {
            var c=LandFoundation.context(player,parking.core());
            var cart=parking.cart();
            require(parking.owned(c) && l.getEntity(wagon.getUUID())==wagon && player.hasLineOfSight(wagon)
                    && cart.unpark(c),"Подойдите к повозке и проверьте доступ к стоянке");
            if (!cart.home()) book.stands.remove(parking.tap());
            book.setDirty();
            player.displayClientMessage(Component.literal(cart.home()?"На повозке осталось бочек · "+cart.plan().count()
                    :"Последняя бочка снята. Упряжка свободна"),true);
        } catch (IllegalArgumentException | IllegalStateException issue) {
            player.displayClientMessage(Component.literal(String.valueOf(issue.getMessage())),true);
        }
    }

    Trip assign(MilkRoute route,Access a) {
        mutable();
        var c=a.context();
        var worker=route.staff().worker();
        workers.values().removeIf(t->t.finished() && c.roster().townOf(t.route.staff().worker())==null);
        require((workers.size()<LIMIT || workers.containsKey(worker)) && !busy(c.level(),worker),CHANGE);
        for (var other:workers.values()) if (!other.finished()) {
            var p=other.route;
            if (route.team()!=null && p.team()!=null && other.phase!=Phase.RETURN)
                require(!p.team().horse().equals(route.team().horse()) && !p.team().cart().equals(route.team().cart()),
                        "Упряжка уже назначена на другой рейс");
        }
        var t=new Trip(UUID.randomUUID(),route,Phase.HELD);
        var parking=route.team()==null?null:stands.get(route.source());
        if (parking==null) {
            for (int i=0;i<route.count();i++) t.emptyTags.add(a.chest().getItem(SLOT+i).save(lookup));
            if (route.team()!=null) {
                require(stands.size()+workers.values().stream().filter(v->!v.finished() && v.cart!=null).count()<LIMIT,
                        "Освободите стоянку у одного из кранов");
                t.cart=MilkCart.claim(c,t.id,route.team());
            }
        } else {
            require(route.team().equals(parking.inspect(c,route.from(),route.receiver(),route.count())),CHANGE);
            t.cart=parking.cart();
            t.parking=t.cart.order();
            t.emptyTags.addAll(rows(t.cart.save(),"Items",route.count()).copy());
            require(t.emptyTags.size()==route.count(),CHANGE);
            stands.remove(route.source());
        }
        workers.put(worker,t);
        setDirty();
        CheeseJob.stamp(a.tap(),MARK,t.id);
        CheeseJob.stamp(a.end(),MARK,t.id);
        t.move(a.chest(),Phase.PICKUP);
        return t;
    }

    // Astikor movement is tick-based. The resident routine chooses the escort cell and handles actual visits.
    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l)) return;
        var book=get(l);
        if (book.quarantined()) return;
        boolean work=!l.players().isEmpty()
                && ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK;
        for (var parking:book.stands.values()) parking.cart().hold(l);
        for (var t:book.workers.values()) {
            if (t.cart!=null && t.cart.home()) t.cart.hold(l);
            if (!work || !(t.phase==Phase.HAUL && !t.cart.parked() || t.phase==Phase.BACK && t.cart.returning())) continue;
            try {
                var c=t.context(l);
                if (c==null || !t.haulIntact(l)) continue;
                var npc=CheeseJob.employee(c,t.route.staff());
                if (t.cart.advance(c,npc) || t.cart.held()) book.setDirty();
                if (t.cart.held()) t.phase=Phase.HELD;
            } catch (IllegalStateException | IllegalArgumentException blocked) {
                t.reason=blocked.getMessage();
            }
        }
    }

    final class Trip {
        final UUID id;
        final MilkRoute route;
        Phase phase;
        private final ListTag emptyTags=new ListTag();
        private final List<ItemStack> cargo=new ArrayList<>();
        UUID parking;
        private MilkCart cart;
        private String reason;
        Trip(UUID id,MilkRoute route,Phase phase) {
            require(!id.equals(LandBook.NONE),CHANGE);
            this.id=id;
            this.route=route;
            this.phase=phase;
        }

        boolean finished() {return phase==Phase.DONE || phase==Phase.CANCELLED;}
        String status() {
            if (phase==Phase.HELD) return "Сверьте груз и квитанции. Повторный расход остановлен";
            if ((phase==Phase.HAUL || phase==Phase.BACK) && !cart.reason().isBlank()) return cart.reason();
            if (!finished() && reason!=null && !reason.isBlank()) return reason;
            return switch (phase) {
                case PICKUP -> parking==null?"Сыровар идёт за пустой тарой":"Сыровар сверяет задание перед выездом";
                case DRAW -> "Сыровар идёт к накопителю за молоком";
                case WALK -> "Сыровар несёт бочку к месту выдачи";
                case HAUL -> cart.parked()?"Сыровар разгружает повозку":"Сыровар сопровождает повозку";
                case BACK -> "Молоко доставлено. Сыровар ведёт повозку с пустыми бочками обратно к крану";
                case RETURN -> "Молоко доставлено. Сыровар возвращает тару";
                case DONE -> "Доставлено "+route.amount()/1000+" вёдер. "+(route.team()==null?"Бочка в сундуке":"Повозка с бочками у крана");
                case CANCELLED -> "Рейс отменён до выдачи тары";
                case HELD -> throw new IllegalStateException();
            };
        }
        private void park() {
            require(stands.putIfAbsent(route.source(),new MilkParking(route.staff().town(),route.staff().core(),route.from(),cart))==null,CHANGE);
            cart=null;
        }
        void cancel(Context c) {
            require(phase==Phase.PICKUP && c.town().owner().equals(route.staff().owner())
                    && c.town().id().equals(route.staff().town()),CHANGE);
            // The empty team is already hitched. Release only this booking, even if the tap is now missing.
            if (parking!=null) park();
            else if (cart!=null) {
                require(cart.reserved() && cart.release(c.level()),"Проверьте стоянку и номер упряжки");
                cart=null;
            }
            phase=Phase.CANCELLED;
            setDirty();
        }

        private Context context(ServerLevel l) {
            var owner=l.players().stream().filter(p->p.getUUID().equals(route.staff().owner())).findFirst().orElse(null);
            return owner==null?null:LandFoundation.context(owner,route.staff().core());
        }
        private void move(ChestBlockEntity chest,Phase next) {
            chest.getPersistentData().putUUID(MARK,id);
            chest.getPersistentData().putString(STEP,next.name());
            chest.setChanged();
            phase=next;
            setDirty();
        }
        private boolean stamped(CompoundTag tag) {return tag.hasUUID(MARK) && id.equals(tag.getUUID(MARK));}

        // Check the receipts each tick without rescanning the entire vat or loading remote chunks.
        private boolean haulIntact(ServerLevel l) {
            var work=route.staff().work();
            if (!l.hasChunkAt(work) || !l.hasChunkAt(route.source()) || phase!=Phase.BACK && !l.hasChunkAt(route.receiver())
                    || !(l.getBlockEntity(work) instanceof ChestBlockEntity chest)
                    || !(l.getBlockEntity(route.source()) instanceof MilkVat vat)) return false;
            var end=phase==Phase.BACK?null:l.getBlockEntity(route.receiver());
            var stamp=chest.getPersistentData();
            return stamped(stamp) && phase.name().equals(stamp.getString(STEP))
                    && route.from().tap().equals(vat.identity()) && stamped(SownStrip.marker(vat))
                    && (phase==Phase.BACK || end!=null && stamped(SownStrip.marker(end)) && milk(vat)==route.stock()-route.amount()
                    && milk(end)==route.initial());
        }

        private Access resolve(ServerLevel l) {
            if (phase==Phase.HELD || finished()) return null;
            try {
                var c=context(l);
                require(c!=null,"Для рейса владелец должен быть у поселения");
                var a=route.access(c,phase!=Phase.PICKUP,phase!=Phase.PICKUP && phase!=Phase.DRAW,
                        phase==Phase.RETURN || phase==Phase.BACK,parking!=null);
                var stamp=a.chest().getPersistentData();
                require(stamped(stamp) && phase.name().equals(stamp.getString(STEP))
                        && (phase==Phase.RETURN || phase==Phase.BACK && haulIntact(l)
                        || phase!=Phase.BACK && stamped(SownStrip.marker(a.tap())) && stamped(SownStrip.marker(a.end()))),
                        "Сверьте метки сундука и обеих ёмкостей");
                if (parking!=null && (phase==Phase.PICKUP || phase==Phase.DRAW)) {
                    require(cart!=null && cart.available(c) && emptyTags.equals(cart.save().get("Items")),
                            "Проверьте стоянку и пустые бочки");
                } else if (phase==Phase.PICKUP) {
                    for (int i=0;i<route.count();i++)
                        require(emptyTags.get(i).equals(a.chest().getItem(SLOT+i).save(lookup)),CHANGE);
                    if (route.team()!=null) require(cart!=null && cart.ready(c),
                            "Верните выбранную упряжку к крану");
                }
                else if (phase==Phase.DRAW) {
                    require(cart==null || cart.ready(c),"Проверьте упряжку и крепления бочек");
                    for (var item:cargo)
                        require(MilkCarrier.ready(l,route.source(),route.staff().owner(),route.from(),route.portion(),item),CHANGE);
                }
                reason=null;
                return a;
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                reason=unavailable.getMessage();
                return null;
            }
        }

        BlockPos target(ServerLevel l) {
            if (resolve(l)==null) return null;
            return switch (phase) {
                case PICKUP, RETURN -> route.staff().work();
                case DRAW, BACK -> route.source();
                case WALK, HAUL -> route.receiver();
                default -> null;
            };
        }
        BlockPos stand(ServerLevel l,BlockPos focus) {
            if (phase==Phase.BACK) return cart.home()?route.team().loading():cart.escort(l);
            if (phase==Phase.HAUL) return cart.parked()?route.team().unloading():cart.escort(l);
            if (phase==Phase.DRAW && cart!=null) return route.team().loading();
            return ResidentRoutines.adjacent(l,focus);
        }

        boolean arrive(ServerLevel l,BlockPos focus) {
            if (phase==Phase.HAUL && !cart.parked() || phase==Phase.BACK && !cart.home()) return false;
            if (!focus.equals(target(l))) return false;
            var a=resolve(l);
            if (a==null) return false;
            var p=Vec3.atCenterOf(focus);
            if (a.npc().distanceToSqr(p)>9) return false;
            var eye=a.npc().getEyePosition();
            var aim=l.getBlockEntity(focus) instanceof MilkVat?MilkVatLayout.tapAim(focus,eye):p;
            var hit=l.clip(new ClipContext(eye,aim,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,a.npc()));
            if (hit.getType()!=HitResult.Type.MISS && !hit.getBlockPos().equals(focus)) return false;
            var before=phase;
            var c=a.context();
            var chest=a.chest();
            if (phase==Phase.DRAW && parking==null && cart!=null && !cart.canLoad(c,a.npc())) {
                reason=cart.reason();
                return false;
            }
            // Any exception after this point retains the actual items and cannot replay a draw.
            phase=Phase.HELD;
            setDirty();
            switch (before) {
                case PICKUP -> {
                    if (parking==null) for (int i=0;i<route.count();i++) {
                        var item=chest.removeItemNoUpdate(SLOT+i);
                        if (!item.isEmpty()) cargo.add(item);
                        if (!MilkCarrier.empty(item) || !emptyTags.get(i).equals(item.save(lookup))) return false;
                    }
                    move(chest,Phase.DRAW);
                }
                case DRAW -> {
                    if (parking!=null) {
                        cargo.addAll(cart.collect(c,a.npc()));
                        if (cargo.isEmpty() && cart.home()) {phase=Phase.DRAW;reason=cart.reason();return false;}
                        if (!cart.reserved() || cargo.size()!=route.count()) return false;
                        for (int i=0;i<cargo.size();i++) if (!emptyTags.get(i).equals(cargo.get(i).save(lookup))
                                || !MilkCarrier.ready(l,route.source(),route.staff().owner(),route.from(),route.portion(),cargo.get(i))) return false;
                    }
                    for (var item:cargo)
                        if (!MilkCarrier.take(l,route.source(),route.staff().owner(),route.from(),route.portion(),item)) return false;
                    if (milk(a.tap())!=route.stock()-route.amount()) return false;
                    if (cart==null) move(chest,Phase.WALK);
                    else {
                        if (!cart.load(c,a.npc(),cargo) || !cargo.stream().allMatch(ItemStack::isEmpty)) return false;
                        cargo.clear();
                        move(chest,Phase.HAUL);
                    }
                }
                case WALK, HAUL -> {
                    if (cart!=null) {
                        cargo.addAll(cart.unload(c,a.npc()));
                        if (cargo.isEmpty() && !cart.held() && cart.loaded()) {phase=Phase.HAUL;return false;}
                    }
                    if (cargo.size()!=route.count() || !cargo.stream().allMatch(s->MilkCarrier.loaded(s,route.portion()))) return false;
                    for (var item:cargo) {
                        boolean ok=route.to().equals(DairyDestination.BARREL)
                                ?MilkCarrier.pour(l,route.receiver(),route.amount(),item)
                                :MilkCarrier.store(l,route.receiver(),route.staff().owner(),route.to(),item);
                        if (!ok || !MilkCarrier.empty(item)) return false;
                    }
                    if (milk(a.end())!=route.initial()+route.amount()) return false;
                    if (cart==null) move(chest,Phase.RETURN);
                    else {
                        if (!cart.back(c,a.npc(),cargo) || !cargo.stream().allMatch(ItemStack::isEmpty)) return false;
                        cargo.clear();
                        move(chest,Phase.BACK);
                    }
                }
                case BACK -> {
                    if (!cart.home() || !cart.hold(l)) {phase=Phase.BACK;return false;}
                    park();
                    move(chest,Phase.DONE);
                }
                case RETURN -> {
                    for (int i=0;i<route.count();i++) {
                        var item=cargo.get(i);
                        if (!chest.getItem(SLOT+i).isEmpty() || !MilkCarrier.empty(item)) return false;
                        chest.setItem(SLOT+i,item);
                        if (!ItemStack.matches(item,chest.getItem(SLOT+i))) return false;
                        cargo.set(i,ItemStack.EMPTY);
                    }
                    cargo.clear();
                    move(chest,Phase.DONE);
                }
                default -> throw new IllegalStateException(CHANGE);
            }
            return true;
        }

        CompoundTag save() {
            var t=new CompoundTag();
            t.putUUID("Order",id);
            t.put("Route",route.save());
            if (parking!=null) t.putUUID("Parking",parking);
            t.putString("Phase",phase.name());
            t.put("Empty",emptyTags.copy());
            var items=new ListTag();
            for (var item:cargo) if (!item.isEmpty()) items.add(item.save(lookup));
            t.put("Cargo",items);
            if (cart!=null) t.put("Cart",cart.save());
            return t;
        }

        void restore(CompoundTag row) {
            if (row.contains("Parking")) {
                parking=row.getUUID("Parking");
                require(route.team()!=null && !parking.equals(id) && !parking.equals(LandBook.NONE),CHANGE);
            }
            var empties=rows(row,"Empty",route.count());
            require(empties.size()==route.count(),CHANGE);
            for (var tag:empties) {
                var item=ItemStack.parse(lookup,tag).orElseThrow();
                require(MilkCarrier.empty(item) && tag.equals(item.save(lookup)),CHANGE);
                emptyTags.add(tag.copy());
            }
            for (var tag:rows(row,"Cargo",route.count())) {
                var item=ItemStack.parse(lookup,tag).orElseThrow();
                boolean full=MilkCarrier.loaded(item,route.portion());
                require(phase==Phase.WALK?full:MilkCarrier.empty(item) || phase==Phase.HELD && full,CHANGE);
                cargo.add(item);
            }
            if (row.contains("Cart")) {
                cart=MilkCart.read(row.getCompound("Cart"));
                require(cart.order().equals(parking==null?id:parking) && cart.plan().equals(route.team()),CHANGE);
                if (cart.loaded()) {
                    require(cargo.isEmpty(),CHANGE);
                    for (var tag:rows(cart.save(),"Items",route.count()))
                        require(MilkCarrier.loaded(ItemStack.parse(lookup,tag).orElseThrow(),route.portion()),CHANGE);
                }
            }
            if (phase!=Phase.HELD) {
                boolean carrying=phase==Phase.DRAW && parking==null || phase==Phase.WALK || phase==Phase.RETURN;
                require(cargo.size()==(carrying?route.count():0),CHANGE);
                require(switch (phase) {
                    case PICKUP, DRAW -> route.team()==null?cart==null:cart!=null && (parking==null?cart.reserved()
                            :cart.home() && emptyTags.equals(cart.save().get("Items")));
                    case BACK -> cart!=null && (cart.returning() || cart.home());
                    case WALK -> route.team()==null && cart==null;
                    case HAUL -> cart!=null && cart.loaded();
                    default -> cart==null;
                },CHANGE);
            }
            require(save().equals(row),CHANGE);
        }
    }

    static MilkRun load(CompoundTag root,HolderLookup.Provider lookup) {
        var book=new MilkRun(lookup);
        try {
            header(root);
            var ids=new java.util.HashSet<UUID>();
            var positions=new java.util.HashSet<BlockPos>();
            var resources=new java.util.HashSet<UUID>();
            var harnesses=new java.util.HashSet<UUID>();
            if (root.contains("Stands")) for (var tag:rows(root,"Stands",LIMIT)) {
                var place=MilkParking.read((CompoundTag)tag);
                var cart=place.cart();
                require(book.stands.putIfAbsent(place.tap(),place)==null && harnesses.add(cart.order())
                        && resources.add(cart.plan().horse()) && resources.add(cart.plan().cart()),CHANGE);
            }
            for (var tag:rows(root,"Trips",LIMIT)) {
                var row=(CompoundTag)tag;
                var route=MilkRoute.read(row.getCompound("Route"));
                var t=book.new Trip(row.getUUID("Order"),route,Phase.valueOf(row.getString("Phase")));
                require(ids.add(t.id) && book.workers.putIfAbsent(route.staff().worker(),t)==null,CHANGE);
                t.restore(row);
                if (t.finished()) continue;
                require(positions.add(route.source()) && positions.add(route.receiver())
                        && positions.add(route.staff().work()) && resources.add(route.from().tap())
                        && (route.to().equals(DairyDestination.BARREL) || resources.add(route.to().tap())),CHANGE);
                if (route.team()!=null && t.phase!=Phase.RETURN) require(!book.stands.containsKey(route.source())
                        && resources.add(route.team().horse()) && resources.add(route.team().cart())
                        && harnesses.add(t.parking==null?t.id:t.parking),CHANGE);
            }
        } catch (RuntimeException invalid) {
            book.quarantine(root,invalid);
        }
        return book;
    }

    @Override CompoundTag encode(CompoundTag root) {
        var trips=new ListTag();
        for (var t:workers.values()) trips.add(t.save());
        root.put("Trips",trips);
        var parked=new ListTag();
        for (var p:stands.values()) parked.add(p.save());
        root.put("Stands",parked);
        return root;
    }
}
