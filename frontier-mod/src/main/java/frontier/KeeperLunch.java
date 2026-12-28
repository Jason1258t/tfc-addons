package frontier;

import frontier.LunchLedger.Phase;
import frontier.LunchLedger.Receipt;
import frontier.PrivatePayroll.Account;
import frontier.SettlementRoster.Town;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Shared walk, payment, consumption and bowl return for K3 and K5. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class KeeperLunch {
    public record View(UUID worker, UUID meal, UUID receipt, String phase, long paid, long balance, boolean fed) {}
    private KeeperLunch() {}

    interface Diner {
        Town town();
        boolean privatePayer();
        UUID npc();
        UUID employer();
        long balance();
        LunchLedger lunches();
        void replace(LunchLedger next);
        CourierAccess access(ServerPlayer owner,UUID townId,BlockPos store,ChestBlockEntity chest);
        CourierAccess approach(ServerPlayer owner,Restaurant.Counter counter);
    }

    private static Diner keeper(ServerLevel level,Town town,Account initial) {
        return new Diner() {
            private Account account=initial;
            public Town town() { return town; }
            public boolean privatePayer() { return true; }
            public UUID npc() { return account.npc(); }
            public UUID employer() { return account.employer(); }
            public long balance() { return account.balance(); }
            public LunchLedger lunches() { return account.lunches(); }
            public void replace(LunchLedger next) {
                account=SettlementRoster.get(level).updatePrivate(town,account,account.lunch(next));
            }
            public CourierAccess access(ServerPlayer owner,UUID townId,BlockPos store,ChestBlockEntity chest) {
                if (!town.id().equals(townId) || !store.equals(chest.getBlockPos()))
                    throw new IllegalArgumentException("Чужой прилавок");
                return KeeperLunch.access(owner,town,account,chest,true);
            }
            public CourierAccess approach(ServerPlayer owner,Restaurant.Counter counter) {
                return KeeperLunch.access(owner,town,account,counter.store(),counter.binding().reservation()!=null);
            }
        };
    }

    static long window(ServerLevel level) {
        return mealWindow(level.getDayTime());
    }

    static long mealWindow(long dayTime) {
        var p=ResidentRoutinePolicy.get().phase(dayTime);
        return p.activity()==ResidentRoutinePolicy.Activity.FOOD ? p.day()*24000+p.index() : -1;
    }

    static View find(ServerPlayer actor, UUID id) {
        var level=actor.serverLevel();
        if (!level.getServer().isSameThread() || actor.isSpectator() || !actor.isAlive())
            throw new IllegalArgumentException("Нужен владелец");
        var roster=SettlementRoster.get(level);
        roster.mutable();
        for (var t:roster.towns()) for (var a:t.privateAccounts.values()) {
            var book=a.lunches();
            for (var r:book.receipts()) if (r.id().equals(id)) {
                if (!actor.getUUID().equals(a.employer())) throw new IllegalArgumentException("Чужая квитанция");
                var phase=r==book.receipts().getLast() ? book.phase() : Phase.DONE;
                return new View(a.npc(),r.meal(),id,r.spoiled()?"SPOILED":phase.name(),a.paid(),a.balance(),
                        !r.spoiled() && (phase==Phase.EATEN || phase==Phase.DONE));
            }
        }
        return null;
    }

    public static View status(ServerPlayer owner,UUID id) {
        var result=find(owner,id);
        if (result==null) throw new IllegalArgumentException("Не найден заказ кладовщика");
        return result;
    }

    public static boolean pending(ServerLevel level,UUID worker) {
        var town=SettlementRoster.get(level).townOf(worker);
        var account=town==null ? null : town.privateAccounts.get(worker);
        return account!=null && account.lunches().pending();
    }

    public static UUID latest(ServerPlayer owner,UUID worker) {
        var receipts=owned(owner,worker).lunches().receipts();
        return receipts.isEmpty() ? null : receipts.getLast().meal();
    }

    public static boolean privateOrder(ServerPlayer owner,UUID order) {
        var seats=KitchenJob.ownedBinding(owner,order).reservation();
        return seats!=null && seats.keeper();
    }

    static Diner owned(ServerPlayer owner,UUID worker) {
        var level=owner.serverLevel();
        if (!level.getServer().isSameThread() || owner.isSpectator() || !owner.isAlive() || !owner.mayBuild())
            throw new IllegalArgumentException("Нужен владелец");
        var roster=SettlementRoster.get(level);
        roster.mutable();
        var town=roster.townOf(worker);
        var a=town==null ? null : town.privateAccounts.get(worker);
        if (a==null || !owner.getUUID().equals(a.employer()) || !a.person().equals(town.residence(worker))
                || SettlementPayroll.get(level).used(worker)
                || SettlementService.context(owner,BlockPos.of(town.core()),true).town()!=town)
            throw new IllegalArgumentException("Нужен ваш частный кладовщик");
        return keeper(level,town,a);
    }

    static boolean eligible(ServerLevel level,Town town,UUID worker) {
        return eligible(level,town,worker,false);
    }

    static boolean eligible(ServerLevel level,Town town,UUID worker,boolean replacement) {
        var a=town.privateAccounts.get(worker);
        return a!=null && a.available() && (replacement || a.balance()>=Supper.EACH) && !a.lunches().pending()
                && a.employer().equals(town.owner()) && a.person().equals(town.residence(worker))
                && !SettlementPayroll.get(level).used(worker) && !CourierJob.pending(level,worker);
    }

    private static View view(Diner diner,WorkerMeal order) {
        var a=diner.town().privateAccounts.get(diner.npc());
        return new View(a.npc(),order.meal(),order.receipt(),order.phase(),a.paid(),a.balance(),
                order.phase().equals("EATEN") || order.phase().equals("DONE"));
    }

    public static View choose(ServerPlayer owner,UUID worker) {
        var diner=owned(owner,worker);
        var level=owner.serverLevel();
        if (CourierJob.pending(level,worker))
            throw new IllegalArgumentException("Сначала завершите доставку или верните груз");
        var account=diner.town().privateAccounts.get(worker);
        if (!account.available()) throw new IllegalArgumentException("Проверьте договор и выплату заработка");
        return view(diner,WorkerMeal.choose(owner,diner));
    }

    public static View reservedStatus(ServerPlayer owner,UUID worker,UUID order) {
        var diner=owned(owner,worker);
        return view(diner,WorkerMeal.status(owner,diner,order));
    }

    public static View cancel(ServerPlayer owner,UUID worker,UUID order) {
        var diner=owned(owner,worker);
        return view(diner,WorkerMeal.cancel(owner,diner,order));
    }

    public static View request(ServerPlayer owner,UUID meal,UUID worker,UUID id) {
        var old=find(owner,id);
        if (old!=null) {
            if (!old.worker().equals(worker) || !old.meal().equals(meal) || privateOrder(owner,meal))
                throw new IllegalArgumentException("Номер использован для другого обеда");
            return old;
        }
        var level=owner.serverLevel();
        if (SettlementPayroll.get(level).claimed(id)) throw new IllegalArgumentException("Номер покупки занят");
        // Reject before opening a till. A queued return still has a loaded cart.
        var roster=SettlementRoster.get(level);
        var town=roster.townOf(worker);
        var a=town==null ? null : town.privateAccounts.get(worker);
        if (a==null || !owner.getUUID().equals(a.employer()) || a.state()!=PrivatePayroll.State.ACTIVE)
            throw new IllegalArgumentException("Нужен ваш частный кладовщик.");
        if (CourierJob.pending(level,worker))
            throw new IllegalArgumentException("Сначала завершите доставку или верните груз.");
        var counter=Restaurant.counter(owner,meal,true,false);
        if (counter.binding().reservation()!=null) throw new IllegalArgumentException("Обе порции забронированы");
        var menu=counter.till().menu();
        long now=window(level);
        if (now<0 || !town.id().equals(counter.binding().town())
                || menu.available()==0 || menu.price()!=RestaurantCounter.PRICE)
            throw new IllegalArgumentException("Нужны обеденный перерыв, свободный частный кладовщик и свежий суп");
        access(owner,town,a,counter.store(),false);
        SettlementJournal.get(level).requireMealBooking();
        var next=a.lunches().begin(id,meal,now,menu.price(),a.balance());
        roster.updatePrivate(town,a,a.lunch(next));
        return status(owner,id);
    }

    private static CourierAccess access(ServerPlayer actor,Town town,Account a,ChestBlockEntity store,boolean reserved) {
        var level=actor.serverLevel();
        var payroll=SettlementPayroll.get(level);
        var b=CourierAccess.employment(town,payroll,actor.getUUID(),a.npc(),store.getBlockPos());
        if (b==null || b.form()!=SettlementResidency.Form.PRIVATE || town.privateAccounts.get(a.npc())!=a
                || !a.person().equals(town.residence(a.npc())) || !actor.getUUID().equals(a.employer())
                || payroll.used(a.npc()) || CourierJob.pending(level,a.npc())
                || !(PrivateEmployment.live(level,town,a) instanceof Mob mob) || level.getEntity(a.npc())!=mob
                || mob.isPassenger() || !level.mayInteract(actor,mob.blockPosition())
                || !CourierAccess.permitted(level,actor,new BlockPos[]{mob.blockPosition(),b.source(),b.receiver()}))
            throw new IllegalArgumentException("Проверьте кладовщика и доступ к прилавку");
        if (reserved) {
            TerritoryGuard.site(actor,town.id(),b.source(),false);
            TerritoryGuard.site(actor,town.id(),BlockPos.of(a.cash()),false);
        }
        return new CourierAccess(b,mob,SettlementService.farmChest(level,b.source(),actor),store);
    }

    static boolean serving(ServerLevel level,Town t,UUID meal) {
        for (var resident:t.residents()) {
            var book=SettlementPayroll.get(level).wallet(resident.npc()).lunches();
            if (book.pending() && book.receipts().getLast().meal().equals(meal)) return true;
        }
        for (var a:t.privateAccounts.values()) {
            var book=a.lunches();
            if (book.pending() && book.receipts().getLast().meal().equals(meal)) return true;
        }
        return false;
    }

    static boolean walking(ServerLevel level,UUID worker) {
        var t=SettlementRoster.get(level).townOf(worker);
        return t!=null && t.lunchWalks.containsKey(worker) && !CourierJob.pending(level,worker);
    }

    static void stop(Town t,UUID worker) {
        var walk=t.lunchWalks.remove(worker);
        if (walk!=null) walk.stop();
    }

    private static void phase(Diner a,Phase next,CompoundTag item) {
        a.replace(a.lunches().advance(next,item));
    }

    private static boolean tagged(ItemStack dish,UUID receipt) {
        var n=dish.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        return dish.getCount()==1 && KitchenTfc.is(dish,KitchenTfc.SOUP) && n.hasUUID(RestaurantCounter.BILL)
                && n.getUUID(RestaurantCounter.BILL).equals(receipt);
    }

    static void requirePayment(LunchLedger book,Receipt receipt,long currentWindow) {
        if (book.phase()!=Phase.WALKING || currentWindow<0 || currentWindow!=receipt.window()
                || !book.receipts().getLast().equals(receipt))
            throw new IllegalStateException("Сверьте билет и время обеденного перерыва");
    }

    // Only the detached image is filled from the wallet. Before any real inventory is changed
    // transact() commits the corresponding hold to SettlementJournal. A split save stays held.
    private static void buy(ServerLevel level,Diner a,Receipt r,Restaurant.Counter sale) {
        requirePayment(a.lunches(),r,window(level));
        var counter=sale.till();
        if (a.balance()<r.charge() || r.price()!=counter.menu().price() || counter.menu().available()<1)
            throw new IllegalArgumentException("Нет денег или порций");
        SettlementJournal.get(level).requireMealPayment(sale.store().getPersistentData().getCompound(RestaurantCounter.KEY));
        var bag=new SimpleContainer(36);
        var spur=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("numismatics:spur")).orElseThrow();
        if (r.charge()>0) bag.setItem(0,new ItemStack(spur,r.charge()));
        var customer=new FarmStore.Port(bag,new CompoundTag(),()->{});
        var result=Restaurant.payWorker(level,counter,customer,a.npc(),r.id(),
                ()->phase(a,Phase.PAYING,new CompoundTag()));
        var dish=bag.getItem(0);
        if (!result.equals("OK") || !tagged(dish,r.id()) || bag.countItem(spur)!=0)
            throw new IllegalStateException("Нужна сверка покупки");
        phase(a,Phase.PAID,(CompoundTag)dish.save(level.registryAccess()));
    }

    private static void eat(ServerLevel level,Diner a,Receipt r,CourierAccess access,Restaurant.Counter sale) {
        var mob=access.mob();
        if (mob.isUsingItem()) return;
        var hand=InteractionHand.MAIN_HAND;
        boolean packed=a.lunches().phase()==Phase.PAID;
        if (packed && !mob.getMainHandItem().isEmpty()) return;
        var dish=packed ? ItemStack.parse(level.registryAccess(),a.lunches().cargo())
                .orElseThrow(()->new IllegalStateException("Нет порции")) : mob.getMainHandItem();
        if (!tagged(dish,r.id())) throw new IllegalStateException("Проверьте порцию");
        boolean spoiled=KitchenTfc.rottenSoup(KitchenReadiness.detached(level,dish));
        var counter=sale.till();
        int i=counter.verifyServing(a.npc(),r.id(),dish,item->KitchenReadiness.detached(level,item),
                KitchenTfc::rottenSoup,spoiled);
        if (spoiled) {
            var walk=a.town().lunchWalks.computeIfAbsent(a.npc(),k->new CourierWalk());
            var target=sale.binding().store();
            var front=target.relative(sale.store().getBlockState().getValue(ChestBlock.FACING));
            if (!walk.arrived(level,access,target,front)) return;
            stop(a.town(),a.npc());
            counter.inspect(item->KitchenReadiness.detached(level,item));
            var previous=MealClaims.till(sale.store());
            var till=previous==null ? UUID.randomUUID() : previous;
            var returned=a.lunches().spoiled(till,i);
            counter.returnSpoiled(a.npc(),r.id(),i,till,dish,item->KitchenReadiness.detached(level,item),KitchenTfc::rottenSoup,()->{
                if (!packed) mob.setItemInHand(hand,ItemStack.EMPTY);
                a.replace(returned);
            });
            return;
        }
        if (!KitchenTfc.fresh(dish)) throw new IllegalStateException("Не подтверждена свежесть блюда");
        if (packed) {
            phase(a,Phase.EATING,new CompoundTag());
            mob.setItemInHand(hand,dish);
        }
        mob.startUsingItem(hand);
    }

    // In this NeoForge build cancelling alone returns -1 to updateUsingItem, which
    // can still run completeUsingItem. Clear the use state, retaining the actual item.
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void beforeBite(LivingEntityUseItemEvent.Tick event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)
                || !KitchenTfc.is(event.getItem(),KitchenTfc.SOUP)) return;
        var data=event.getItem().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        if (!data.hasUUID(RestaurantCounter.BILL)) return;
        var t=SettlementRoster.get(level).townOf(mob.getUUID());
        if (t==null) return;
        var account=t.privateAccounts.get(mob.getUUID());
        var book=account==null ? SettlementPayroll.get(level).wallet(mob.getUUID()).lunches() : account.lunches();
        if (book.phase()!=Phase.EATING || !tagged(event.getItem(),book.receipts().getLast().id())) return;
        if (!KitchenTfc.fresh(KitchenReadiness.detached(level,event.getItem()))) {
            mob.stopUsingItem();
            event.setCanceled(true);
        }
    }

    /** TFC's ForgeEventHandler.onItemUseFinish replaces exhausted soup with the actual ceramic bowl. */
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void consumed(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)
                || !KitchenTfc.is(event.getItem(),KitchenTfc.SOUP)
                || !KitchenTfc.is(event.getResultStack(),KitchenTfc.BOWL) || event.getResultStack().getCount()!=1) return;
        var t=SettlementRoster.get(level).townOf(mob.getUUID());
        if (t==null || level.getEntity(mob.getUUID())!=mob) return;
        var privateAccount=t.privateAccounts.get(mob.getUUID());
        Diner a=privateAccount!=null ? keeper(level,t,privateAccount) : MunicipalLunch.active(level,t,mob.getUUID());
        if (a==null || a.lunches().phase()!=Phase.EATING || !tagged(event.getItem(),a.lunches().receipts().getLast().id())) return;
        try {
            if (KitchenTfc.fresh(KitchenReadiness.detached(level,event.getItem())))
                phase(a,Phase.EATEN,new CompoundTag());
        } catch (IllegalStateException|IllegalArgumentException held) {
            // The real bowl is still delivered by TFC. Never fabricate another dish on a split save.
            org.slf4j.LoggerFactory.getLogger(KeeperLunch.class).warn("Lunch held for {}",a.npc(),held);
        }
    }

    private static void giveBack(ServerLevel level,Diner a,Receipt r,Mob mob,RestaurantCounter counter) {
        var bowl=mob.getMainHandItem();
        if (!KitchenTfc.is(bowl,KitchenTfc.BOWL) || bowl.getCount()!=1 || mob.isUsingItem()) return;
        var bag=new SimpleContainer(36);
        bag.setItem(0,bowl.copy());
        var bill=new CompoundTag();
        bill.putUUID("Meal",r.meal());
        bill.putBoolean("Eaten",true);
        var data=new CompoundTag();
        data.put(RestaurantCounter.key(r.id()),bill);
        var result=counter.transact(new FarmStore.Port(bag,data,()->{}),a.npc(),r.id(),true,
                ()->mob.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY));
        if ("OK".equals(result) && bag.isEmpty()) phase(a,Phase.DONE,new CompoundTag());
    }

    private static void step(ServerLevel level,Town t,Diner a) {
        var book=a.lunches();
        var r=book.receipts().getLast();
        if (book.phase()==Phase.WALKING && !r.reserved() && window(level)!=r.window()) {
            stop(t,a.npc());
            a.replace(book.cancel());
            return;
        }
        var owner=level.players().stream().filter(p->p.getUUID().equals(a.employer())).findFirst().orElse(null);
        if (owner==null || CourierJob.pending(level,a.npc())) {
            stop(t,a.npc());
            return;
        }
        if (r.reserved() && book.phase()==Phase.WALKING) {
            var phase=WorkerMeal.waiting(owner,a,r);
            if (!phase.equals("WALKING")) {
                stop(t,a.npc());
                if (phase.equals("CANCELLED")) a.replace(book.cancel());
                return;
            }
            long window=window(level);
            if (window>r.window()) {
                a.replace(book.defer(window));
                book=a.lunches();
                r=book.receipts().getLast();
            }
        }
        var counter=Restaurant.counter(owner,r.meal(),true,false);
        if (!t.id().equals(counter.binding().town()) || r.reserved()!=(counter.binding().reservation()!=null)
                || r.reserved() && !Supper.matchesWorker(owner,r.meal(),a.npc(),r.id(),a.privatePayer()))
            throw new IllegalArgumentException("Сверьте именной билет работника");
        var access=a.approach(owner,counter);
        var mob=access.mob();
        var target=counter.binding().store();
        if (book.phase()==Phase.WALKING) {
            if (mob.isUsingItem() || !mob.getMainHandItem().isEmpty()) return;
            var walk=t.lunchWalks.computeIfAbsent(a.npc(),k->new CourierWalk());
            var front=target.relative(counter.store().getBlockState().getValue(ChestBlock.FACING));
            if (!walk.arrived(level,access,target,front)) return;
            stop(t,a.npc());
            MealClaims.checkIssue(owner,a,r,counter);
            buy(level,a,r,counter);
            return;
        }
        if (!counter.till().outstanding(r.id(),a.npc())) return;
        if (book.phase()==Phase.PAID || book.phase()==Phase.EATING) eat(level,a,r,access,counter);
        else if (book.phase()==Phase.EATEN) {
            var walk=t.lunchWalks.computeIfAbsent(a.npc(),k->new CourierWalk());
            if (!walk.arrived(level,access,target)) return;
            stop(t,a.npc());
            giveBack(level,a,r,mob,counter.till());
        }
    }

    private static void serve(ServerLevel level,Town town,Diner diner) {
        if (diner==null || !diner.lunches().pending() || diner.lunches().phase()==Phase.PAYING) return;
        try {
            step(level,town,diner);
        } catch (IllegalStateException|IllegalArgumentException unavailable) {
            stop(town,diner.npc());
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime()%5!=0) return;
        var roster=SettlementRoster.get(level);
        if (roster.quarantined()) return;
        for (var town:roster.towns()) {
            for (var a:town.privateAccounts.values())
                if (a.lunches().pending()) serve(level,town,keeper(level,town,a));
            for (var r:town.residents())
                serve(level,town,MunicipalLunch.active(level,town,r.npc()));
        }
    }
}
