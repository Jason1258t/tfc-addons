package frontier;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static frontier.PizzaCargo.Slot.*;
import static frontier.Territory.require;

/** One running ticket per kitchen. A second copy on the chest is a witness, never an item source. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class PizzaOrders extends SettlementData {
    enum Phase { PICKUP, MIX, SAUCE, BAKE, RETURN, READY, HELD }
    private final Map<BlockPos,Run> active=new LinkedHashMap<>();
    private final HolderLookup.Provider lookup;
    private static final int LIMIT=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES;

    PizzaOrders(HolderLookup.Provider lookup) { this.lookup=lookup; }

    static PizzaOrders get(ServerLevel l) {
        if (!l.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(l,"frontier_pizza",()->new PizzaOrders(l.registryAccess()),PizzaOrders::load);
    }

    static boolean locked(ServerLevel l,UUID cook,BlockPos store) {
        var book=get(l);
        return book.quarantined() || book.active.containsKey(store) || book.byCook(cook)!=null
                || l.hasChunkAt(store) && l.getBlockEntity(store) instanceof ChestBlockEntity box
                && box.getPersistentData().contains(PizzaTicket.ACTIVE);
    }

    Run byCook(UUID cook) {
        for (var run:active.values()) if (run.point.cook().equals(cook)) return run;
        return null;
    }

    Run at(BlockPos store) { mutable(); return active.get(store); }

    private void index(Run r) {
        require(active.size()<LIMIT && !active.containsKey(r.point.store()) && byCook(r.point.cook())==null,
                "Повар или прилавок уже заняты");
        for (var other:active.values())
            require(!other.point.pot().equals(r.point.pot()) && !other.menu.top().equals(r.menu.top())
                    && !other.menu.bowl().equals(r.menu.bowl()) && !other.ticket.order().equals(r.ticket.order())
                    && !other.ticket.receipt().equals(r.ticket.receipt()) && !other.ticket.buyer().equals(r.ticket.buyer()),
                    "Оборудование или посетитель уже заняты другим заказом");
        active.put(r.point.store(),r);
    }

    Run order(ServerPlayer actor,PizzaTicket.Menu menu) {
        mutable();
        var l=actor.serverLevel();
        var point=menu.point();
        var box=PizzaTicket.nearby(actor,point);
        require(menu.write().equals(box.getPersistentData().get(PizzaTicket.SIGN))
                && !locked(l,point.cook(),point.store()) && !KitchenPurchase.locked(l,point.cook())
                && !CourierJob.book(l).occupied(point.store()),"Обновите меню или дождитесь доставки");
        var ticket=new PizzaTicket(UUID.randomUUID(),actor.getUUID(),UUID.randomUUID(),menu);
        var a=menu.check(l,ticket.order(),true);
        require(a.store()==box && menu.route(l) && KitchenJob.free(l,a,menu.binding(ticket.order()))
                && !PotReserve.present(a) && KitchenTfc.ready(a.pot(),true),"Освободите котелок и проходы к оборудованию");
        var tray=box.getPersistentData().getCompound(RestaurantCounter.KEY);
        require(!tray.contains("Pending") && (!tray.hasUUID("Meal") || !KeeperLunch.serving(l,
                SettlementRoster.get(l).town(point.town()),tray.getUUID("Meal"))),"Дождитесь возврата миски");
        var run=new Run(ticket);
        run.plan(l,box,FarmInventory.copy(box,box.getContainerSize(),Restaurant::denomination));
        require(run.witness.observe(l,a),"Проверьте прилавок");
        index(run);
        run.saveTo(box);
        var routines=ResidentRoutineData.get(l);
        var prior=routines.observation(point.cook());
        if (prior!=null && prior.core()==menu.core().asLong() && prior.owner().equals(point.owner())) {
            var policy=ResidentRoutinePolicy.get();
            var phase=policy.phase(l.getDayTime());
            var now=l.getGameTime();
            routines.observe(new ResidentRoutineData.Observation(point.cook(),prior.core(),prior.owner(),phase,
                    ResidentRoutinePolicy.State.UNOBSERVED,prior.food(),prior.target(),policy.retry(phase,null,now),now));
        }
        return run;
    }

    @Override CompoundTag encode(CompoundTag root) {
        var list=new ListTag();
        for (var run:active.values()) list.add(run.write());
        root.put("Orders",list);
        return root;
    }

    static PizzaOrders load(CompoundTag root,HolderLookup.Provider lookup) {
        var book=new PizzaOrders(lookup);
        try {
            header(root);
            for (var n:rows(root,"Orders",LIMIT)) {
                var tag=(CompoundTag)n;
                var run=book.new Run(PizzaTicket.read(tag.getCompound("Ticket")));
                run.phase=Phase.valueOf(tag.getString("Phase"));
                run.cargo=PizzaCargo.read(lookup,tag.getCompound("Cargo"));
                run.work=tag.getCompound("Work").copy();
                run.refuel=tag.getBoolean("Refuel");
                run.slot=tag.getInt("Slot");
                run.validate();
                require(tag.equals(run.write()),"Несогласованная запись пиццы");
                book.index(run);
            }
        } catch (RuntimeException invalid) {
            book.active.clear();
            book.quarantine(root,invalid);
        }
        return book;
    }

    // Firmalife swaps the stack on a single tick. Observe that transition even between AI visits.
    // The observer never moves a cook, consumes fuel or removes an item.
    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l)) return;
        var book=get(l);
        for (var r:book.active.values()) if (r.phase==Phase.BAKE && !r.work.isEmpty() && !r.busy
                && !r.work.contains("Observed") && l.hasChunkAt(r.point.store())) {
            try {
                if (l.getBlockEntity(r.point.store()) instanceof ChestBlockEntity chest && r.matches(chest)) {
                    var oven=r.oven(l);
                    if (oven.observeTransition()) {
                        r.work=oven.snapshot();
                        r.saveTo(chest);
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                r.reason="Проверьте загруженную печь и прежнюю заготовку";
            }
        }
    }

    final class Run {
        final PizzaTicket ticket;
        final PizzaTicket.Menu menu;
        final DiningRoom.Counter point;
        private final KitchenAccess.Witness witness=new KitchenAccess.Witness();
        Phase phase=Phase.PICKUP;
        PizzaCargo cargo=new PizzaCargo();
        CompoundTag work=new CompoundTag();
        int slot=-1;
        boolean refuel;
        private KitchenOven oven;
        private boolean busy,mutating;
        private String reason="";

        Run(PizzaTicket ticket) {
            this.ticket=ticket;
            menu=ticket.menu();
            point=menu.point();
        }

        CompoundTag write() {
            var n=new CompoundTag();
            n.put("Ticket",ticket.write());
            n.putString("Phase",phase.name());
            n.put("Cargo",cargo.write(lookup));
            n.put("Work",work.copy());
            n.putInt("Slot",slot);
            n.putBoolean("Refuel",refuel);
            return n;
        }

        void validate() {
            if (phase==Phase.HELD) return;
            require(!refuel || (phase==Phase.SAUCE || phase==Phase.BAKE) && !cargo.has(LOG) && !work.isEmpty(),"Дрова");
            require(phase==Phase.READY ? slot>=0 && slot<27 : slot==-1,"Ячейка");
            if (phase==Phase.PICKUP || phase==Phase.READY) {
                require(cargo.items.isEmpty() && cargo.extras.isEmpty() && cargo.source.isEmpty(),"Груз");
                require(phase==Phase.READY ? KitchenPizza.COOKED.equals(work.getString("id")) : work.isEmpty(),"Блюдо");
                return;
            }
            require(cargo.has(PEEL) && cargo.has(DISH)==(phase==Phase.RETURN),"Лопата и пицца");
            if (phase==Phase.RETURN) {
                require(work.isEmpty() && KitchenTfc.is(cargo.get(DISH),KitchenPizza.COOKED),"Возврат");
                return;
            }
            boolean baking=phase==Phase.BAKE && !work.isEmpty();
            require(cargo.has(BASE)==(phase!=Phase.MIX && !baking) && (!baking || !cargo.has(SAUCE)),"Основа");
            if (!baking) require(cargo.has(GRATED)!=cargo.has(SLICE) && cargo.has(KNIFE)==cargo.has(SLICE),"Гауда");
            if (phase==Phase.BAKE) require(baking ? KitchenPizza.RAW.equals(work.getCompound("Raw").getString("id"))
                    :cargo.has(SAUCE),"Печь");
            else if (!work.isEmpty()) require(work.getString("Part").equals(phase==Phase.MIX?"BASE":"SAUCE"),"Закладка");
        }

        boolean matches(ChestBlockEntity box) {
            return !box.isRemoved() && point.store().equals(box.getBlockPos())
                    && point.write().equals(box.getPersistentData().get(DiningRoom.KEY))
                    && write().equals(box.getPersistentData().get(PizzaTicket.ACTIVE));
        }

        private void saveTo(ChestBlockEntity box) {
            changed();
            box.getPersistentData().put(PizzaTicket.ACTIVE,write());
            box.setChanged();
        }

        private void finish(ChestBlockEntity box) {
            box.getPersistentData().remove(PizzaTicket.ACTIVE);
            box.setChanged();
            active.remove(point.store(),this);
            changed();
        }

        String status() {
            if (phase==Phase.HELD) return "Нужна сверка заказа и груза повара";
            if (!reason.isBlank()) return reason;
            if (refuel) return "Повару нужны дрова с прилавка";
            return switch (phase) {
                case PICKUP -> "Заказ принят, повар заберёт продукты в рабочую смену";
                case MIX -> "Замес основ в чаше";
                case SAUCE -> "Томатный соус в котелке";
                case BAKE -> "Сборка и выпечка в печи";
                case RETURN -> "Повар несёт пиццу на прилавок";
                case READY -> "Пицца ждёт покупателя";
                case HELD -> throw new IllegalStateException();
            };
        }

        private BlockPos focus() {
            if (refuel) return point.store();
            return switch (phase) {
                case PICKUP,RETURN -> point.store();
                case MIX -> menu.bowl();
                case SAUCE -> point.pot();
                case BAKE -> menu.top().below();
                case READY,HELD -> null;
            };
        }

        private KitchenAccess access(ServerLevel l) {
            mutable();
            var a=menu.check(l,ticket.order(),false);
            require(active.get(point.store())==this && witness.observe(l,a) && matches(a.store()),
                    "Сверьте заказ в журнале и на прежнем прилавке");
            return a;
        }

        BlockPos target(ServerLevel l) {
            if (busy || focus()==null) return null;
            try {
                access(l);
                return focus();
            } catch (RuntimeException unavailable) {
                reason="Проверьте договор повара, права и сохранность кухни";
                return null;
            }
        }

        private PizzaCargo plan(ServerLevel l,ChestBlockEntity box,FarmInventory image) {
            var bowl=l.getBlockEntity(menu.bowl());
            var top=l.getBlockEntity(menu.top());
            require(bowl!=null && top!=null && !KitchenPrep.busy(bowl)
                    && !top.getPersistentData().contains("FrontierPizza"),"Освободите чашу и печь");
            var tank=(IFluidHandler)DairyTfc.read(bowl,"getInventory");
            var pot=l.getBlockEntity(point.pot());
            return PizzaCargo.plan(l,box,image,KitchenPrep.dose(tank.getFluidInTank(0).getAmount()),
                    KitchenPrep.dose(KitchenWater.volume(pot)));
        }

        private void hold(ChestBlockEntity box) {
            mutating=true;
            changed();
            box.getPersistentData().getCompound(PizzaTicket.ACTIVE).putBoolean("Changing",true);
            box.setChanged();
        }

        private void pickup(ServerLevel l,ChestBlockEntity box) {
            int n=box.getContainerSize();
            var image=FarmInventory.copy(box,n,Restaurant::denomination);
            if (refuel) {
                var log=PizzaCargo.log(image,n);
                hold(box);
                cargo.put(LOG,log);
                refuel=false;
            } else {
                var next=plan(l,box,image);
                hold(box);
                cargo=next;
                box.getPersistentData().remove(PizzaCargo.STOCK);
                phase=!cargo.has(BASE)?Phase.MIX:!cargo.has(SAUCE)?Phase.SAUCE:Phase.BAKE;
            }
            image.apply(box,image.changes(box,lookup),lookup);
        }

        private void prep(ServerLevel l,KitchenAccess a) throws ReflectiveOperationException {
            boolean base=phase==Phase.MIX;
            var part=base?KitchenPrep.Part.BASE:KitchenPrep.Part.SAUCE;
            var pos=base?menu.bowl():point.pot();
            if (work.isEmpty()) {
                try {
                    var job=KitchenPrep.start(l,pos,a.npc(),part,ticket.order(),cargo.ingredients(base),cargo.get(base?OIL:WATER));
                    work=job.snapshot();
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    if (KitchenPrep.busy(l.getBlockEntity(pos))) mutating=true;
                    throw e;
                }
                return;
            }
            var job=KitchenPrep.resume(l,pos,part,ticket.order(),work);
            switch (job.inspect()) {
                case WAIT -> { return; }
                case CHECK -> throw new IllegalStateException("Проверьте посуду и закладку");
                case ADD_LOG -> {
                    if (!cargo.has(LOG)) { refuel=true; return; }
                    hold(a.store());
                    job.addLog(cargo.get(LOG));
                    work=job.snapshot();
                }
                case LIGHT -> { hold(a.store()); job.light(); }
                case READY -> {
                    hold(a.store());
                    try { cargo.prepared(base,job.collect()); }
                    catch (RuntimeException | LinkageError e) {
                        cargo.extras.addAll(job.disputed());
                        throw e;
                    }
                    work=new CompoundTag();
                    phase=cargo.has(SAUCE)?Phase.BAKE:Phase.SAUCE;
                }
            }
        }

        private KitchenOven oven(ServerLevel l) {
            if (oven==null || !oven.attached()) oven=KitchenOven.resume(l,menu.top(),ticket.order(),work);
            return oven;
        }

        private void bake(ServerLevel l,KitchenAccess a) throws ReflectiveOperationException {
            if (work.isEmpty()) {
                var batch=cargo.assemble(l);
                try { oven=KitchenOven.begin(l,menu.top(),ticket.order(),batch); }
                catch (RuntimeException | LinkageError e) {
                    if (l.getBlockEntity(menu.top()).getPersistentData().contains("FrontierPizza")) mutating=true;
                    throw e;
                }
                hold(a.store());
                cargo.loaded(batch);
                work=oven.snapshot();
                return;
            }
            var hot=oven(l);
            if (!cargo.has(LOG) && !work.contains("Observed") && hot.needsFuelSample()) {
                refuel=true;
                return;
            }
            var reading=hot.inspect(cargo.get(LOG));
            switch (reading.step()) {
                case CHECK -> throw new IllegalStateException("Сверьте печь и уберите посторонние блюда");
                case INSULATE -> throw new IllegalStateException("Утеплите три стороны печи");
                case WAIT -> { }
                case FUEL -> { hold(a.store()); hot.fire(cargo.get(LOG)); }
                case TAKE -> {
                    hold(a.store());
                    try { cargo.put(DISH,hot.take(a.npc(),cargo.get(PEEL))); }
                    catch (KitchenOven.Dispute dispute) {
                        cargo.extras.addAll(dispute.held());
                        throw dispute;
                    }
                    phase=Phase.RETURN;
                    work=new CompoundTag();
                    oven=null;
                    return;
                }
            }
            work=hot.snapshot();
        }

        private void deliver(ServerLevel l,ChestBlockEntity box) {
            var image=FarmInventory.copy(box,box.getContainerSize(),Restaurant::denomination);
            var dish=cargo.get(DISH);
            // Return a spoiled serving too. It is never sold and only the owner may write it off.
            require(KitchenTfc.is(dish,KitchenPizza.COOKED) && dish.getCount()==1,"Сверьте пиццу");
            var copy=dish.copy();
            PizzaSale.stamp(copy,ticket);
            cargo.items.put(DISH,copy);
            PizzaCargo.Delivery sent;
            try { sent=cargo.deliver(image,box.getContainerSize(),lookup); }
            finally { cargo.items.put(DISH,dish); }
            hold(box);
            image.apply(box,image.changes(box,lookup),lookup);
            slot=sent.slot();
            box.getPersistentData().put(PizzaCargo.STOCK,sent.stock());
            work=KitchenOven.image(l,copy);
            cargo=new PizzaCargo();
            phase=Phase.READY;
        }

        boolean arrive(ServerLevel l,BlockPos expected) {
            if (busy || !expected.equals(focus()) || ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()
                    !=ResidentRoutinePolicy.Activity.WORK) return false;
            busy=true;
            mutating=false;
            ChestBlockEntity box=null;
            try {
                var a=access(l);
                box=a.store();
                var npc=a.npc();
                var at=phase==Phase.BAKE && !refuel?menu.top():expected;
                var hit=l.clip(new ClipContext(npc.getEyePosition(),at.getCenter(),ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,npc));
                require(npc.onGround() && npc.distanceToSqr(at.getCenter())<=9
                        && (hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(at)),"Освободите подход повару");
                var before=write();
                if (refuel || phase==Phase.PICKUP) pickup(l,box);
                else switch (phase) {
                    case MIX,SAUCE -> prep(l,a);
                    case BAKE -> bake(l,a);
                    case RETURN -> deliver(l,box);
                    default -> throw new IllegalStateException("Нет этапа для повара");
                }
                reason="";
                if (mutating || !before.equals(write())) saveTo(box);
                return true;
            } catch (RuntimeException | ReflectiveOperationException | LinkageError failure) {
                if (mutating) {
                    phase=Phase.HELD;
                    saveTo(box);
                }
                reason=failure instanceof IllegalArgumentException || failure instanceof IllegalStateException
                        ?String.valueOf(failure.getMessage()):"Проверьте рецепт, утварь и доступ к кухне";
                return false;
            } finally { busy=false; }
        }

        void collect(ServerPlayer actor,UUID receipt,int price) {
            var l=actor.serverLevel();
            var box=PizzaTicket.nearby(actor,point);
            require(!busy && phase==Phase.READY && matches(box) && active.get(point.store())==this,
                    "Сверьте заказ и прилавок");
            busy=true;
            mutating=false;
            try {
                var store=new FarmStore.Port(box,box.getPersistentData(),box::setChanged);
                PizzaSale.pay(ticket,actor.getUUID(),receipt,price,store,slot,Restaurant.customer(actor),
                        lookup,Restaurant::denomination,Restaurant.journal(l),
                        x->KitchenTfc.is(x,KitchenPizza.COOKED) && work.equals(KitchenOven.image(l,x))
                                && KitchenTfc.fresh(KitchenReadiness.detached(l,x)),()->hold(box));
                finish(box);
            } catch (RuntimeException | LinkageError failure) {
                if (mutating) {
                    phase=Phase.HELD;
                    saveTo(box);
                }
                throw failure;
            } finally { busy=false; }
        }

        boolean onTray(ChestBlockEntity box) {
            if (phase!=Phase.READY || !matches(box)) return false;
            var dish=box.getItem(slot);
            return PizzaSale.labelled(dish,ticket.receipt()) && KitchenTfc.is(dish,KitchenPizza.COOKED);
        }

        boolean expired(ServerLevel l,ChestBlockEntity box) {
            if (!onTray(box)) return false;
            var expected=ItemStack.parse(l.registryAccess(),work.copy()).orElse(ItemStack.EMPTY);
            var actual=KitchenReadiness.detached(l,box.getItem(slot));
            return KitchenTfc.rotten(expected,KitchenPizza.COOKED) && KitchenTfc.rotten(actual,KitchenPizza.COOKED)
                    && KitchenOven.image(l,expected).equals(KitchenOven.image(l,actual));
        }

        void discard(ServerPlayer actor) {
            var l=actor.serverLevel();
            var box=PizzaTicket.nearby(actor,point);
            require(!busy && point.owner().equals(actor.getUUID()) && active.get(point.store())==this
                    && expired(l,box),"Сверьте порчу пиццы и номер заказа");
            var folder=Restaurant.journal(l);
            RestaurantCounter.verify(folder.resolve(ticket.order()+"-0.sale"),null);
            RestaurantCounter.claim(folder,ticket.order(),0,ticket.buyer(),ticket.receipt(),".discard");
            finish(box);
        }

        void cancel(ServerPlayer actor) {
            var box=PizzaTicket.nearby(actor,point);
            require(!busy && phase==Phase.PICKUP && active.get(point.store())==this && matches(box)
                    && (ticket.buyer().equals(actor.getUUID()) || point.owner().equals(actor.getUUID())),
                    "Отменить заказ можно до получения продуктов поваром");
            finish(box);
        }
    }
}
