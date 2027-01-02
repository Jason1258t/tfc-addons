package frontier;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import static frontier.Territory.require;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MailRoutes extends SettlementData {
    static final int LIMIT=1024;
    static final int RETRY_TICKS=200;
    final Map<UUID,Address> boxes=new LinkedHashMap<>();
    final Map<UUID,Trip> trips=new LinkedHashMap<>();
    final Map<UUID,MailReturns.Stored> returnsAtCore=new LinkedHashMap<>();
    final HolderLookup.Provider lookup;
    MailRoutes(HolderLookup.Provider lookup) {this.lookup=lookup;}
    static MailRoutes get(ServerLevel l) {
        return get(l,"frontier_mail",()->new MailRoutes(l.registryAccess()),MailRoutes::load);
    }

    enum Slot { ORDER, PARCEL }

    static final class Address {
        final UUID seal,owner,town;
        final BlockPos pos;
        final String name;
        final MailRules rules=new MailRules();
        final MailStaff staff=new MailStaff();
        ItemStack inbox=ItemStack.EMPTY,parcel=ItemStack.EMPTY,returned=ItemStack.EMPTY;
        List<ItemStack> refund=List.of();
        UUID received,parcelId,sender;
        boolean declining;
        MailReturns.Depot forward;
        long reminded=Long.MIN_VALUE;
        PizzaTicket lastSale,refundTicket;
        void refund(Trip t) {
            require(t.ticket!=null && t.ticket.buyer().equals(owner) && free(Slot.ORDER),"Сверьте получателя возврата");
            refund=t.purse;
            refundTicket=t.ticket;
        }
        String note="";
        Address(UUID seal,UUID owner,UUID town,BlockPos pos,String name) {
            require(!seal.equals(LandBook.NONE) && !owner.equals(LandBook.NONE) && !town.equals(LandBook.NONE)
                    && !name.isBlank() && name.length()<=64,"Проверьте почтовый адрес");
            this.seal=seal; this.owner=owner; this.town=town; this.pos=pos.immutable(); this.name=name;
        }
        boolean free(Slot slot) {
            return slot==Slot.ORDER?inbox.isEmpty() && refund.isEmpty():parcel.isEmpty();
        }
        boolean free() {return free(Slot.ORDER) && free(Slot.PARCEL);}
        ItemStack contents(Slot slot) {return slot==Slot.ORDER?inbox:parcel;}
        UUID receipt(Slot slot) {return slot==Slot.ORDER?received:parcelId;}
        void clear(Slot slot) {
            if (slot==Slot.ORDER) inbox=ItemStack.EMPTY;
            else { parcel=ItemStack.EMPTY; parcelId=sender=null; forward=null; declining=false; reminded=Long.MIN_VALUE; }
        }
        boolean intact(ServerLevel l) {
            return l.hasChunkAt(pos) && l.getBlockEntity(pos) instanceof MailboxBlock.Box b && !b.isRemoved()
                    && owner.equals(b.owner) && seal.equals(b.seal) && town.equals(Territory.get(l).townAt(pos))
                    && land(l,pos,owner) && FreeFarmCounter.unclaimed(l,pos);
        }
        CompoundTag save(HolderLookup.Provider registry) {
            var n=new CompoundTag();
            n.putUUID("Seal",seal); n.putUUID("Owner",owner); n.putUUID("Town",town);
            n.putLong("Pos",pos.asLong()); n.putString("Name",name); n.putString("Note",note);
            if (lastSale!=null) n.put("Sale",lastSale.write());
            if (refundTicket!=null) n.put("RefundTicket",refundTicket.write());
            n.put("Rules",rules.save());
            staff.save(n);
            if (!parcel.isEmpty()) {
                n.put("Parcel",parcel.save(registry));
                n.putUUID("ParcelId",parcelId);
                if (sender!=null) n.putUUID("Sender",sender);
                if (forward!=null) n.put("Forward",forward.write());
                if (declining) n.putBoolean("Declined",true);
                if (reminded!=Long.MIN_VALUE) n.putLong("Reminded",reminded);
            }
            if (received!=null) n.putUUID("Received",received);
            if (!inbox.isEmpty()) n.put("Inbox",inbox.save(registry));
            if (!returned.isEmpty()) n.put("Returned",returned.save(registry));
            n.put("Refund",MailFunds.save(refund,registry));
            return n;
        }
    }

    static boolean land(ServerLevel l,BlockPos p,UUID owner) {
        var plot=Territory.get(l).at(p);
        return plot==null || plot.owner().equals(owner) && plot.state()==Territory.State.ACTIVE
                && (plot.kind()==Territory.Kind.PRIVATE || plot.kind()==Territory.Kind.BUILDING
                || plot.kind()==Territory.Kind.STORAGE);
    }

    enum Phase { WAIT, OUT, BACK, HELD, RESCUE, COLLECT }

    static final class Trip {
        final UUID id,from,to;
        final PizzaTicket ticket;
        final List<ItemStack> purse;
        // WAIT holds a parcel in the outgoing slot. A pizza stays on its kitchen tray until pickup.
        ItemStack cargo;
        Phase phase=Phase.WAIT;
        UUID worker,job,follows;
        final CourierWalk walk=new CourierWalk();
        BlockPos meeting,stand;
        int attempts;
        boolean planned;
        boolean readyForPickup;
        long retryAt;
        MailReturns.Depot depot;

        boolean beforePickup() { return phase==Phase.WAIT || phase==Phase.COLLECT; }
        boolean queued() { return beforePickup() && worker==null && retryAt==0; }
        MailRescue.Seal seal;
        int watch;
        boolean risk;
        String status="";
        Trip(UUID id,UUID from,UUID to,PizzaTicket ticket,List<ItemStack> purse,ItemStack cargo) {
            this.id=id; this.from=from; this.to=to; this.ticket=ticket; this.purse=purse; this.cargo=cargo;
        }
        Slot slot() {return ticket==null?Slot.PARCEL:Slot.ORDER;}
        int total() {return ticket==null?0:ticket.menu().price()+MailFunds.FEE;}
        BlockPos source(MailRoutes book) {
            if (depot!=null) return depot.road(book.boxes.get(to));
            return ticket==null?book.boxes.get(from).pos:ticket.menu().point().store();
        }
        String label() {
            if (phase==Phase.HELD) return "Нужна сверка квитанции";
            if (follows!=null) return phase==Phase.BACK?"Возврат после первой остановки":"В сумке · вторая остановка";
            if (!status.isEmpty()) return status;
            if (retryAt!=0) return "Рейс отложен · повторим проверку пути";
            return switch (phase) {
                case WAIT -> "Ожидает отправки";
                case COLLECT -> "Отказ · курьер заберёт у получателя";
                case OUT -> seal==null?"Курьер в пути":"Сменщик в пути";
                case RESCUE -> "Посылка опечатана";
                case BACK -> "Возвращается отправителю";
                default -> throw new IllegalStateException();
            };
        }
        CompoundTag save(HolderLookup.Provider registry) {
            var n=new CompoundTag();
            n.putUUID("Id",id); n.putUUID("To",to); n.putString("Phase",phase.name());
            if (seal!=null) {
                n.put("Recovery",seal.write());
                n.putInt("Watch",watch);
                n.putBoolean("Risk",risk);
            }
            if (depot!=null) n.put("Depot",depot.write());
            if (retryAt!=0) n.putLong("RetryAt",retryAt);
            if (follows!=null) n.putUUID("Follows",follows);
            if (from!=null) n.putUUID("From",from);
            if (ticket!=null) n.put("Ticket",ticket.write());
            if (worker!=null) { n.putUUID("Worker",worker); n.putUUID("Job",job); }
            if (!cargo.isEmpty()) n.put("Cargo",cargo.save(registry));
            n.put("Coins",MailFunds.save(purse,registry));
            return n;
        }
    }

    Address address(UUID owner,UUID town) {
        mutable();
        for (var a:boxes.values()) if (a.owner.equals(owner) && a.town.equals(town)) return a;
        return null;
    }
    Trip incoming(UUID seal,Slot slot) {
        for (var t:trips.values()) if (t.to.equals(seal) && t.slot()==slot) return t;
        return null;
    }
    Trip outgoing(UUID seal) {
        for (var t:trips.values()) if (seal.equals(t.from)) return t;
        return null;
    }
    boolean removable(BlockPos p,UUID seal) {
        return !quarantined() && !boxes.containsKey(seal) && boxes.values().stream().noneMatch(a->a.pos.equals(p));
    }
    void register(Address a) {
        mutable();
        require(boxes.size()<LIMIT && address(a.owner,a.town)==null && removable(a.pos,a.seal),
                "Сначала отключите прежний ящик в этом поселении");
        boxes.put(a.seal,a);
        changed();
    }
    void reconnect(Address a) {
        register(a);
        for (var dest:boxes.values())
            if (dest.forward!=null && a.owner.equals(dest.sender) && a.town.equals(dest.town)) dest.forward=null;
    }
    void remove(Address a) {
        mutable();
        require(a.free() && a.returned.isEmpty() && incoming(a.seal,Slot.ORDER)==null && incoming(a.seal,Slot.PARCEL)==null && outgoing(a.seal)==null && boxes.remove(a.seal,a),
                "Получите почту и завершите рейсы перед отключением");
        changed();
    }
    static boolean pending(ServerLevel l,UUID worker) {
        var book=get(l);
        return book.quarantined() || book.trips.values().stream().anyMatch(t->worker.equals(t.worker));
    }
    static boolean walking(ServerLevel l,UUID worker) {
        return !get(l).quarantined() && pending(l,worker) && MailCourier.shift(l);
    }
    boolean owes(UUID cook) {
        return quarantined() || trips.values().stream().anyMatch(t->t.ticket!=null && t.ticket.menu().point().cook().equals(cook));
    }
    boolean ordered(UUID buyer) {
        return quarantined() || trips.values().stream().anyMatch(t->t.ticket!=null && t.ticket.buyer().equals(buyer));
    }
    boolean assigned(UUID receipt) {return quarantined() || trips.containsKey(receipt);}

    boolean available(Address dest,Slot slot) {
        return !quarantined() && dest!=null && boxes.get(dest.seal)==dest && incoming(dest.seal,slot)==null && dest.free(slot);
    }

    // A waiting parcel already has a stack in the journal. Only its phase proves pickup.
    void defer(Trip t,long now,String reason) {
        if (trips.get(t.id)!=t || t.retryAt!=0 || t.follows!=null || t.phase==Phase.HELD || t.phase==Phase.RESCUE) return;
        t.walk.stop();
        if (t.beforePickup()) {
            t.worker=null;
            t.job=null;
        }
        t.readyForPickup=false;
        t.stand=t.meeting=null;
        t.attempts=0;
        t.retryAt=Math.addExact(now,RETRY_TICKS);
        t.status=reason+" · повторим проверку";
        changed();
    }

    boolean due(Trip t,long now) {
        if (t.retryAt==0) return true;
        // A clock restored from an older world copy must not stall mail indefinitely.
        if (t.retryAt>now && t.retryAt-now<=RETRY_TICKS) return false;
        t.retryAt=0;
        t.status="";
        changed();
        return true;
    }

    // LinkedHashMap order is also the on-disk list order. Started trips keep their carrier.
    boolean firstReady(Trip candidate) {
        if (!candidate.queued()) return false;
        var town=boxes.get(candidate.to).town;
        for (var t:trips.values()) {
            if (t==candidate) return true;
            if (t.queued() && (t.ticket==null || t.readyForPickup)
                    && town.equals(boxes.get(t.to).town)) return false;
        }
        return false;
    }

    boolean allowed(Trip t) {
        return t.ticket!=null || t.depot!=null || boxes.get(t.to).rules.accepts(boxes.get(t.from).owner);
    }

    void decline(Address a,UUID receipt) {
        mutable();
        require(boxes.get(a.seal)==a && a.sender!=null && !a.declining && a.parcelId.equals(receipt)
                && !a.parcel.isEmpty(),"Посылка уже изменилась");
        a.declining=true;
        a.note="Отказ принят. Ожидаем свободное место для возврата у отправителя";
        changed();
    }

    // With no address, only an explicit departure can authorize a return through the town.
    void collect(Address dest) {
        if (!dest.declining || trips.size()>=LIMIT || trips.containsKey(dest.parcelId)) return;
        var src=address(dest.sender,dest.town);
        var forward=dest.forward;
        if (src==null) {
            if (forward==null || MailReturns.full(this)) return;
        } else if (src.pos.getY()!=dest.pos.getY() || outgoing(src.seal)!=null || !src.returned.isEmpty()) return;
        var sender=dest.sender;
        var t=new Trip(dest.parcelId,src==null?null:src.seal,dest.seal,null,List.of(),dest.parcel);
        if (src==null) t.depot=forward;
        t.phase=Phase.COLLECT;
        dest.clear(Slot.PARCEL);
        try { add(t); }
        catch (RuntimeException bad) {
            dest.parcel=t.cargo; dest.parcelId=t.id; dest.sender=sender; dest.forward=forward; dest.declining=true;
            throw bad;
        }
        dest.note="Оформлен обратный рейс";
        if (src!=null) src.note="Получатель отказался от посылки";
    }

    // A refusal can wait for the sender's address before the collection trip exists.
    void keep(Address a,UUID receipt) {
        mutable();
        require(boxes.get(a.seal)==a && receipt!=null,"Проверьте ящик получателя");
        var trip=trips.get(receipt);
        if (trip!=null) {
            require(a.seal.equals(trip.to),"Проверьте получателя возврата");
            stopCollection(trip);
            return;
        }
        require(a.declining && receipt.equals(a.parcelId) && !a.parcel.isEmpty(),"Отказ уже изменился");
        a.declining=false;
        a.note="Отказ отменён. Посылка осталась в ящике";
        changed();
    }

    void stopCollection(Trip t) {
        require(t.phase==Phase.COLLECT && trips.get(t.id)==t,"Проверьте обратный рейс");
        var dest=boxes.get(t.to);
        require(dest.free(Slot.PARCEL),"Посылка уже возвращена");
        dest.parcel=t.cargo; dest.parcelId=t.id; dest.forward=t.depot!=null && address(t.depot.owner(),dest.town)==null?t.depot:null;
        dest.sender=t.depot==null?boxes.get(t.from).owner:t.depot.owner();
        dest.note="Возврат остановлен. Посылка осталась в ящике";
        close(t);
    }

    private void remind(ServerLevel l) {
        long day=SettlementService.day(l);
        for (var a:boxes.values()) {
            if (a.parcel.isEmpty() || a.declining || a.reminded==day) continue;
            var player=l.getServer().getPlayerList().getPlayer(a.owner);
            if (player!=null && player.serverLevel()==l) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "Почта · в ящике "+a.pos.toShortString()+" ждёт посылка × "+a.parcel.getCount()
                        +(a.sender==null?". Заберите её":". Заберите её или оформите отказ")),false);
                a.reminded=day;
                changed();
            }
        }
    }

    void mode(Address a,MailRules.Mode value) {
        mutable();
        require(boxes.get(a.seal)==a,"Обновите адрес");
        a.rules.mode(value);
        enforce(a);
    }

    void contact(Address a,UUID sender,MailRules.Relation value) {
        mutable();
        var other=address(sender,a.town);
        require(boxes.get(a.seal)==a && !a.owner.equals(sender) && (value==null || other!=null),"Обновите список отправителей");
        a.rules.set(sender,other==null?null:other.name,value);
        enforce(a);
    }

    // Revocation covers parcels already accepted for transport, but never a completed delivery.
    private void enforce(Address a) {
        changed();
        var t=incoming(a.seal,Slot.PARCEL);
        if (t==null || allowed(t)) return;
        if (t.phase==Phase.RESCUE) MailRescue.refund(this,t,"Получатель изменил настройки приёма");
        else if (t.phase==Phase.WAIT || t.phase==Phase.OUT) {
            cancel(t);
            boxes.get(t.from).note="Получатель закрыл приём. Посылка возвращается";
        }
    }

    void checkDestination(Address dest,BlockPos start,Slot slot) {
        mutable();
        require(available(dest,slot)
                && !start.equals(dest.pos) && start.getY()==dest.pos.getY(),
                "Нужен свободный почтовый ящик на уровне отправителя");
    }

    void add(Trip t) {
        var dest=boxes.get(t.to);
        MailRescue.validate(t);
        require(t.retryAt==0 || t.retryAt>0 && t.follows==null && (t.beforePickup() && t.worker==null
                || t.phase==Phase.OUT || t.phase==Phase.BACK),"Сверьте отложенный рейс");
        if (t.follows!=null) {
            require(dest!=null && (t.ticket!=null || boxes.containsKey(t.from)),"Проверьте вторую остановку");
            MailBag.validate(this,t);
        }
        require((t.phase==Phase.WAIT || t.phase==Phase.COLLECT || t.phase==Phase.HELD || t.phase==Phase.RESCUE || t.worker!=null || t.follows!=null)
                && (t.worker==null || !t.worker.equals(LandBook.NONE) && t.job!=null && !t.job.equals(LandBook.NONE)),
                "Сверьте назначение курьера");
        require(!returnsAtCore.containsKey(t.id) && !trips.containsKey(t.id) && !t.id.equals(LandBook.NONE) && dest!=null && trips.size()<LIMIT
                && (t.worker==null)==(t.job==null) && (t.worker==null || trips.values().stream().noneMatch(o->t.worker.equals(o.worker))),
                "Сверьте почтовый рейс");
        require(t.phase!=Phase.COLLECT || t.ticket==null && t.seal==null,"Проверьте отказ");
        if (t.depot!=null) MailReturns.validate(this,t,dest);
        else if (t.ticket==null) {
            var src=boxes.get(t.from);
            require(src!=null && src.town.equals(dest.town) && src.returned.isEmpty() && outgoing(t.from)==null
                    && MailMenu.sendable(t.cargo) && t.purse.isEmpty(),"Сверьте отправление");
            require(t.phase==Phase.BACK || t.phase==Phase.COLLECT || t.seal!=null && t.seal.returning() || t.phase==Phase.HELD || allowed(t),"Адресат не принимает эту посылку");
        } else {
            var p=t.ticket.menu().point();
            require(t.from==null && t.ticket.receipt().equals(t.id) && p.town().equals(dest.town)
                    && dest.owner.equals(t.ticket.buyer()) && !ordered(dest.owner) && !t.purse.isEmpty()
                    && (t.phase==Phase.HELD || (t.phase==Phase.WAIT?t.cargo.isEmpty():
                    PizzaSale.labelled(t.cargo,t.id) && KitchenTfc.is(t.cargo,KitchenPizza.COOKED))),
                    "Сверьте чек доставки");
        }
        checkDestination(dest,t.source(this),t.slot());
        if (t.seal!=null) require(t.seal.site().getY()==dest.pos.getY()
                && trips.values().stream().noneMatch(o->o.seal!=null && o.seal.marker().equals(t.seal.marker())),
                "Сверьте место и номер посылки");
        trips.put(t.id,t);
        changed();
    }

    void dispatch(ServerPlayer actor,PizzaOrders.Run run,ChestBlockEntity box,UUID expected) {
        var l=actor.serverLevel();
        var ticket=run.ticket;
        var dest=address(actor.getUUID(),run.point.town());
        checkDestination(dest,run.point.store(),Slot.ORDER);
        require(dest.seal.equals(expected) && dest.intact(l) && ticket.buyer().equals(actor.getUUID())
                && run.matches(box) && !ordered(ticket.buyer()) && !assigned(ticket.receipt())
                && (run.phase==PizzaOrders.Phase.PICKUP || run.onTray(box) && !run.expired(l,box)),
                "Сверьте адрес, чек и состояние пиццы");
        require(FreeFarmCounter.unclaimed(l,ticket.menu().core(),run.point.store())
                && (run.slot<PizzaKeeping.CHEST || FreeFarmCounter.unclaimed(l,PizzaKeeping.shelf(run.point.store(),run.slot))),
                "Для курьера нужны точки за пределами привата FTB Chunks");
        var folder=Restaurant.journal(l);
        for (String end:List.of(".sale",".dispatch",".discard"))
            RestaurantCounter.verify(folder.resolve(ticket.order()+"-0"+end),null);
        var reservation=MailFunds.plan(actor.getInventory(),box,run.menu.price()+MailFunds.FEE,lookup,Restaurant::denomination);
        var t=new Trip(ticket.receipt(),null,dest.seal,ticket,reservation.coins(),ItemStack.EMPTY);
        add(t);
        try {
            reservation.apply();
            actor.containerMenu.broadcastChanges();
        } catch (RuntimeException failed) { t.phase=Phase.HELD; changed(); throw failed; }
    }

    void cancel(Trip t) {
        mutable();
        require(trips.get(t.id)==t && t.phase!=Phase.HELD && t.phase!=Phase.RESCUE,"Рейс уже изменился");
        if (t.phase==Phase.COLLECT) {
            stopCollection(t);
        } else if (t.phase==Phase.WAIT && t.ticket==null) {
            boxes.get(t.from).returned=t.cargo;
            close(t);
        } else if (t.phase==Phase.WAIT) {
            var dest=boxes.get(t.to);
            dest.refund(t);
            dest.note="Доставка отменена. Заберите резерв";
            close(t);
        } else {
            t.phase=Phase.BACK;
            t.retryAt=0;
            t.walk.stop();
            t.status="";
            t.attempts=0;
            changed();
        }
    }
    void close(Trip t) {
        t.walk.stop();
        MailBag.promote(this,t);
        trips.remove(t.id,t);
        changed();
    }

    @Override CompoundTag encode(CompoundTag root) {
        var addresses=new ListTag(); var orders=new ListTag();
        boxes.values().forEach(a->addresses.add(a.save(lookup)));
        trips.values().forEach(t->orders.add(t.save(lookup)));
        if (!returnsAtCore.isEmpty()) {
            var returns=new ListTag();
            returnsAtCore.forEach((id,entry)->returns.add(entry.write(id,lookup)));
            root.put("Returns",returns);
        }
        root.putInt("MailVersion",2);
        root.put("Addresses",addresses); root.put("Trips",orders);
        return root;
    }

    static MailRoutes load(CompoundTag root,HolderLookup.Provider lookup) {
        var book=new MailRoutes(lookup);
        var original=root;
        try {
            header(root);
            // Normalize only proven TFC decay on item copies. Keep the original untouched for quarantine.
            root=root.copy();
            boolean upgraded=!root.contains("MailVersion");
            if (upgraded) root.putInt("MailVersion",2);
            else require(root.getInt("MailVersion")==2,"Проверьте версию журнала почты");
            var parcelIds=new HashSet<UUID>();
            for (var tag:rows(root,"Addresses",LIMIT)) {
                var n=(CompoundTag)tag;
                var a=new Address(n.getUUID("Seal"),n.getUUID("Owner"),n.getUUID("Town"),
                        BlockPos.of(number(n,"Pos")),n.getString("Name"));
                a.note=n.getString("Note");
                if (n.hasUUID("Received")) a.received=n.getUUID("Received");
                if (upgraded) {
                    // In the old layout Inbox held either a stamped pizza or a plain parcel.
                    require(!n.contains("Rules") && !n.contains("Parcel") && !n.contains("ParcelId"),"Неполная запись ящика");
                    if (n.contains("Inbox") && MailMenu.sendable(stack(n,"Inbox",lookup))) {
                        n.put("Parcel",n.getCompound("Inbox"));
                        n.putUUID("ParcelId",n.getUUID("Received"));
                        n.remove("Inbox"); n.remove("Received"); a.received=null;
                    }
                    n.put("Rules",a.rules.save());

                }
                a.rules.load(n.getCompound("Rules"),a.owner);
                a.staff.load(n);
                if (n.contains("Parcel")) {
                    a.parcel=stack(n,"Parcel",lookup);
                    a.parcelId=n.getUUID("ParcelId");
                    if (n.contains("Reminded")) a.reminded=number(n,"Reminded");
                    if (n.hasUUID("Sender")) {
                        a.sender=n.getUUID("Sender");
                        require(!a.sender.equals(a.owner) && !a.sender.equals(LandBook.NONE),"Проверьте отправителя");
                        if (n.contains("Forward")) {
                            a.forward=MailReturns.Depot.read(n.getCompound("Forward"));
                            a.forward.check(a);
                            require(a.sender.equals(a.forward.owner()),"Проверьте владельца возврата");
                        }
                        a.declining=n.getBoolean("Declined");
                    }
                    require(parcelIds.add(a.parcelId) && !a.parcelId.equals(LandBook.NONE) && MailMenu.sendable(a.parcel),"Сверьте посылку");
                }
                if (n.contains("Inbox")) a.inbox=stack(n,"Inbox",lookup);
                if (n.contains("Returned")) a.returned=stack(n,"Returned",lookup);
                if (n.contains("Sale")) {
                    a.lastSale=PizzaTicket.read(n.getCompound("Sale"));
                    require(a.owner.equals(a.lastSale.buyer()) && a.town.equals(a.lastSale.menu().point().town()),
                            "Сверьте чек получателя");
                }
                if (n.contains("RefundTicket")) {
                    a.refundTicket=PizzaTicket.read(n.getCompound("RefundTicket"));
                    require(a.owner.equals(a.refundTicket.buyer()) && a.town.equals(a.refundTicket.menu().point().town()),
                            "Сверьте чек возврата");
                }
                a.refund=MailFunds.read(n,"Refund",a.refundTicket==null?0:a.refundTicket.menu().price()+MailFunds.FEE,lookup);
                require(a.inbox.isEmpty() || a.refund.isEmpty() && a.lastSale!=null && a.lastSale.receipt().equals(a.received)
                        && PizzaSale.labelled(a.inbox,a.received) && KitchenTfc.is(a.inbox,KitchenPizza.COOKED),
                        "Сверьте заказ и возврат");
                book.register(a);
            }
            for (var a:book.boxes.values()) if (a.forward!=null)
                require(book.address(a.sender,a.town)==null,"Отправитель уже подключил ящик");
            if (root.contains("Returns")) for (var tag:rows(root,"Returns",LIMIT)) {
                var n=(CompoundTag)tag;
                var id=n.getUUID("Receipt");
                require(!id.equals(LandBook.NONE) && parcelIds.add(id),"Повтор квитанции возврата");
                book.returnsAtCore.put(id,new MailReturns.Stored(MailReturns.Depot.read(n),stack(n,"Cargo",lookup)));
            }
            for (var tag:rows(root,"Trips",LIMIT)) {
                var n=(CompoundTag)tag;
                var ticket=n.contains("Ticket")?PizzaTicket.read(n.getCompound("Ticket")):null;
                var t=new Trip(n.getUUID("Id"),n.hasUUID("From")?n.getUUID("From"):null,n.getUUID("To"),ticket,
                        MailFunds.read(n,"Coins",ticket==null?0:ticket.menu().price()+MailFunds.FEE,lookup),
                        n.contains("Cargo")?stack(n,"Cargo",lookup):ItemStack.EMPTY);
                require(!parcelIds.contains(t.id),"Посылка уже доставлена");
                t.phase=Phase.valueOf(n.getString("Phase"));
                if (n.contains("Depot")) t.depot=MailReturns.Depot.read(n.getCompound("Depot"));
                if (n.contains("RetryAt")) t.retryAt=number(n,"RetryAt");
                if (n.hasUUID("Follows")) t.follows=n.getUUID("Follows");
                if (n.hasUUID("Worker")) { t.worker=n.getUUID("Worker"); t.job=n.getUUID("Job"); }
                if (n.contains("Recovery")) {
                    t.seal=MailRescue.Seal.read(n.getCompound("Recovery"));
                    t.watch=n.getInt("Watch"); t.risk=n.getBoolean("Risk");
                }
                book.add(t);
            }
            require(root.equals(book.save(new CompoundTag(),lookup)),"Сверьте журнал почты");
            book.setDirty(upgraded);
        } catch (RuntimeException damaged) {
            book.boxes.clear(); book.trips.clear(); book.returnsAtCore.clear(); book.quarantine(original,damaged);
        }
        return book;
    }

    private static ItemStack stack(CompoundTag n,String key,HolderLookup.Provider lookup) {
        var saved=n.getCompound(key);
        var stack=ItemStack.parse(lookup,saved).orElseThrow();
        require(stack.getCount()<=stack.getMaxStackSize() && CourierFood.validImage(saved,stack,lookup),"Проверьте посылку");
        n.put(key,stack.save(lookup));
        return stack;
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post e) {
        if (!(e.getLevel() instanceof ServerLevel l) || l.getGameTime()%10!=0) return;
        var book=get(l);
        if (book.quarantined()) return;
        if (l.getGameTime()%200==0) book.remind(l);
        for (var a:book.boxes.values()) if (a.declining) book.collect(a);
        for (var t:List.copyOf(book.trips.values())) {
            if (t.phase==Phase.HELD || t.follows!=null || book.trips.get(t.id)!=t) continue;
            try { MailCourier.advance(l,book,t); }
            catch (IllegalArgumentException | IllegalStateException unavailable) {
                t.walk.stop();
                t.status=unavailable.getMessage()==null?"Проверьте маршрут":unavailable.getMessage();
                if (t.beforePickup()) book.defer(t,l.getGameTime(),t.status);
            } catch (RuntimeException | LinkageError failure) {
                t.walk.stop();
                t.retryAt=0; t.phase=Phase.HELD; book.changed();
                org.slf4j.LoggerFactory.getLogger("frontier").warn("Mail {} held",t.id,failure);
            }
        }
    }
}
