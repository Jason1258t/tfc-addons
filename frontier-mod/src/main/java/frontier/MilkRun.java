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
    enum Phase { PICKUP, DRAW, WALK, HAUL, RETURN, DONE, CANCELLED, HELD }
    static final int LIMIT=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES;
    private static final String MARK="FrontierMilkRun", STEP="FrontierMilkStep";
    final Map<UUID,Trip> workers=new LinkedHashMap<>();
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
        for (int i=0;i<route.count();i++) t.emptyTags.add(a.chest().getItem(SLOT+i).save(lookup));
        if (route.team()!=null) t.cart=MilkCart.claim(c,t.id,route.team());
        workers.put(worker,t);
        setDirty();
        CheeseJob.stamp(a.tap(),MARK,t.id);
        CheeseJob.stamp(a.end(),MARK,t.id);
        t.move(a.chest(),Phase.PICKUP);
        return t;
    }

    // Astikor movement is tick-based. The resident routine chooses the escort cell and handles actual visits.
    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l) || l.players().isEmpty()
                || ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()!=ResidentRoutinePolicy.Activity.WORK) return;
        var book=get(l);
        if (book.quarantined()) return;
        for (var t:book.workers.values()) {
            if (t.phase!=Phase.HAUL || t.cart.parked()) continue;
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
            if (phase==Phase.HAUL && !cart.reason().isBlank()) return cart.reason();
            if (!finished() && reason!=null && !reason.isBlank()) return reason;
            return switch (phase) {
                case PICKUP -> "Сыровар идёт за пустой тарой";
                case DRAW -> "Сыровар идёт к накопителю за молоком";
                case WALK -> "Сыровар несёт бочку к месту выдачи";
                case HAUL -> cart.parked()?"Сыровар разгружает повозку":"Сыровар сопровождает повозку";
                case RETURN -> "Молоко доставлено. Сыровар возвращает тару";
                case DONE -> "Доставлено "+route.amount()/1000+" вёдер. Бочки возвращены";
                case CANCELLED -> "Рейс отменён до выдачи тары";
                case HELD -> throw new IllegalStateException();
            };
        }
        void cancel(Context c) {
            require(phase==Phase.PICKUP && c.town().owner().equals(route.staff().owner())
                    && c.town().id().equals(route.staff().town()),CHANGE);
            // The empty team is already hitched. Release only this booking, even if the tap is now missing.
            if (cart!=null) {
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
            if (!l.hasChunkAt(work) || !l.hasChunkAt(route.source()) || !l.hasChunkAt(route.receiver())
                    || !(l.getBlockEntity(work) instanceof ChestBlockEntity chest)
                    || !(l.getBlockEntity(route.source()) instanceof MilkVat vat)) return false;
            var end=l.getBlockEntity(route.receiver());
            var stamp=chest.getPersistentData();
            return stamped(stamp) && phase.name().equals(stamp.getString(STEP))
                    && route.from().tap().equals(vat.identity()) && stamped(SownStrip.marker(vat))
                    && end!=null && stamped(SownStrip.marker(end)) && milk(vat)==route.stock()-route.amount()
                    && milk(end)==route.initial();
        }

        private Access resolve(ServerLevel l) {
            if (phase==Phase.HELD || finished()) return null;
            try {
                var c=context(l);
                require(c!=null,"Для рейса владелец должен быть у поселения");
                var a=route.access(c,phase!=Phase.PICKUP,phase!=Phase.PICKUP && phase!=Phase.DRAW,phase==Phase.RETURN);
                var stamp=a.chest().getPersistentData();
                require(stamped(stamp) && phase.name().equals(stamp.getString(STEP))
                        && (phase==Phase.RETURN || stamped(SownStrip.marker(a.tap())) && stamped(SownStrip.marker(a.end()))),
                        "Сверьте метки сундука и обеих ёмкостей");
                if (phase==Phase.PICKUP) {
                    for (int i=0;i<route.count();i++)
                        require(emptyTags.get(i).equals(a.chest().getItem(SLOT+i).save(lookup)),CHANGE);
                    if (route.team()!=null) require(cart!=null && cart.ready(c),
                            "Верните выбранную упряжку к крану");
                }
                if (phase==Phase.DRAW) {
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
                case DRAW -> route.source();
                case WALK, HAUL -> route.receiver();
                default -> null;
            };
        }
        BlockPos stand(ServerLevel l,BlockPos focus) {
            if (phase==Phase.HAUL) return cart.parked()?route.team().unloading():cart.escort(l);
            if (phase==Phase.DRAW && cart!=null) return route.team().loading();
            return ResidentRoutines.adjacent(l,focus);
        }

        boolean arrive(ServerLevel l,BlockPos focus) {
            if (phase==Phase.HAUL && !cart.parked()) return false;
            if (!focus.equals(target(l))) return false;
            var a=resolve(l);
            if (a==null) return false;
            var p=Vec3.atCenterOf(focus);
            if (a.npc().distanceToSqr(p)>9) return false;
            var hit=l.clip(new ClipContext(a.npc().getEyePosition(),p,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,a.npc()));
            if (hit.getType()!=HitResult.Type.MISS && !hit.getBlockPos().equals(focus)) return false;
            var before=phase;
            var c=a.context();
            var chest=a.chest();
            if (phase==Phase.DRAW && cart!=null && !cart.canLoad(c,a.npc())) {
                reason=cart.reason();
                return false;
            }
            // Any exception after this point retains the actual items and cannot replay a draw.
            phase=Phase.HELD;
            setDirty();
            switch (before) {
                case PICKUP -> {
                    for (int i=0;i<route.count();i++) {
                        var item=chest.removeItemNoUpdate(SLOT+i);
                        if (!item.isEmpty()) cargo.add(item);
                        if (!MilkCarrier.empty(item) || !emptyTags.get(i).equals(item.save(lookup))) return false;
                    }
                    move(chest,Phase.DRAW);
                }
                case DRAW -> {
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
                        if (!cart.release(l)) return false;
                        cart=null;
                    }
                    if (cargo.size()!=route.count() || !cargo.stream().allMatch(s->MilkCarrier.loaded(s,route.portion()))) return false;
                    for (var item:cargo) {
                        boolean ok=route.to().equals(DairyDestination.BARREL)
                                ?MilkCarrier.pour(l,route.receiver(),route.amount(),item)
                                :MilkCarrier.store(l,route.receiver(),route.staff().owner(),route.to(),item);
                        if (!ok || !MilkCarrier.empty(item)) return false;
                    }
                    if (milk(a.end())!=route.initial()+route.amount()) return false;
                    move(chest,Phase.RETURN);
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
            t.putString("Phase",phase.name());
            t.put("Empty",emptyTags.copy());
            var items=new ListTag();
            for (var item:cargo) if (!item.isEmpty()) items.add(item.save(lookup));
            t.put("Cargo",items);
            if (cart!=null) t.put("Cart",cart.save());
            return t;
        }

        void restore(CompoundTag row) {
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
                require(cart.order().equals(id) && cart.plan().equals(route.team()),CHANGE);
                if (cart.loaded()) {
                    require(cargo.isEmpty(),CHANGE);
                    for (var tag:rows(cart.save(),"Items",route.count()))
                        require(MilkCarrier.loaded(ItemStack.parse(lookup,tag).orElseThrow(),route.portion()),CHANGE);
                }
            }
            if (phase!=Phase.HELD) {
                boolean carrying=phase==Phase.DRAW || phase==Phase.WALK || phase==Phase.RETURN;
                require(cargo.size()==(carrying?route.count():0),CHANGE);
                require(switch (phase) {
                    case PICKUP, DRAW -> route.team()==null?cart==null:cart!=null && cart.reserved();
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
                if (route.team()!=null && t.phase!=Phase.RETURN) require(resources.add(route.team().horse()) && resources.add(route.team().cart()),CHANGE);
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
        return root;
    }
}
