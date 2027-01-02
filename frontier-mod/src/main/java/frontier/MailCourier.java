package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import static frontier.MailRoutes.*;
import static frontier.Territory.require;

/** Paid town and restaurant contracts. The ordinary courier goal owns movement on both legs. */
final class MailCourier {
    private MailCourier() {}
    static boolean shift(ServerLevel l) {
        return ResidentRoutinePolicy.get().phase(l.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK;
    }

    private static CourierAccess carrier(ServerLevel l,MailRoutes book,SettlementRoster.Town town,Trip t,BlockPos start,BlockPos end) {
        var payroll=SettlementPayroll.get(l);
        var core=BlockPos.of(town.core());
        require(!payroll.quarantined() && !payroll.held(town.core()) && l.hasChunkAt(core)
                && l.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be
                && town.owner().equals(be.owner()) && SettlementService.hiringOpen(be)
                && FreeFarmCounter.unclaimed(l,core,start,end),"Проверьте факторию, доступ и расчёты");
        for (var person:MailStaff.forTown(book,town).candidates(town,t)) {
            var id=person.npc();
            if (t.seal!=null && id.equals(t.seal.lost())) continue;
            boolean privateJob=person.form()==SettlementResidency.Form.PRIVATE;
            var r=town.resident(id);
            if (!privateJob && r==null) continue;
            UUID job=privateJob?person.contract().id():r.vacancy();
            if (t.worker==null?CourierJob.pending(l,id):!t.worker.equals(id) || !job.equals(t.job)) continue;
            if (MunicipalLunch.pending(l,id) || WarehouseVisit.pending(l,id) || LandDevelopment.pending(l,id)) continue;
            if (privateJob) {
                if (t.ticket==null || !PrivateEmployment.canWork(l,id,t.ticket.menu().point().owner())) continue;
            } else {
                var v=town.vacancy(job);
                if (v==null || !town.municipal(id,job) || r.missingSince()!=-1 || !SettlementService.available(l,v)
                        || !WarehouseVisit.paid(payroll.account(id),town.core(),SettlementService.day(l))) continue;
            }
            var found=EasyNpcBridge.find(id,l);
            if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(SettlementService.identity(l,town,id),l,found.handle())
                    || !(EasyNpcBridge.entity(found.handle()) instanceof Mob mob) || l.getEntity(id)!=mob
                    || mob.isRemoved() || !mob.isAlive() || mob.isPassenger() || mob.blockPosition().getY()!=start.getY()
                    || !FreeFarmCounter.unclaimed(l,mob.blockPosition(),BlockPos.of(person.work()))) continue;
            var b=new CourierAccess.Binding(town.id(),town.owner(),core,town.owner(),id,
                    person.form(),job,start,end);
            return new CourierAccess(b,mob,null,null);
        }
        return null;
    }

    static boolean quicker(int hand,int box) { return hand>=0 && hand<box; }

    record Approach(BlockPos stand,int steps) {}
    static Approach best(ServerLevel l,CourierAccess a,BlockPos goal) {
        var center=a.binding().core().atY(goal.getY());
        var best=new Approach(null,Integer.MAX_VALUE);
        for (var side:Direction.Plane.HORIZONTAL) {
            var p=goal.relative(side);
            if (!CourierWalk.clear(l,p) || a.mob().blockPosition().distManhattan(p)>=best.steps) continue;
            int steps=PostRoute.distance(l,a.mob(),center,p);
            if (steps<best.steps) best=new Approach(p,steps);
        }
        return best;
    }

    static MailFunds.Change room(Container bag,ItemStack cargo,HolderLookup.Provider lookup) {
        try {
            return MailFunds.insert(bag,36,List.of(cargo),lookup);
        } catch (IllegalArgumentException full) { return null; }
    }

    private static Approach meeting(ServerLevel l,CourierAccess a,Address dest,ServerPlayer recipient,ItemStack cargo) {
        if (recipient==null || recipient.blockPosition().getY()!=dest.pos.getY()
                || !dest.town.equals(Territory.get(l).townAt(recipient.blockPosition()))
                || !FreeFarmCounter.unclaimed(l,recipient.blockPosition())
                || room(recipient.getInventory(),cargo,recipient.registryAccess())==null) return null;
        return best(l,a,recipient.blockPosition());
    }

    private static void choose(ServerLevel l,CourierAccess a,Trip t,Address dest,ServerPlayer recipient) {
        t.planned=true;
        var box=best(l,a,dest.pos);
        t.stand=box.stand;
        var near=meeting(l,a,dest,recipient,t.cargo);
        if (near!=null && quicker(near.steps,box.steps)) {
            t.meeting=recipient.blockPosition();
            t.stand=near.stand;
        }
    }

    static ChestBlockEntity till(ServerLevel l,Trip t) {
        var p=t.ticket.menu().point();
        require(l.hasChunkAt(p.store()) && p.equals(DiningRoom.registered(l,p.store()))
                && l.getBlockEntity(p.store()) instanceof ChestBlockEntity box && !box.isRemoved()
                && p.write().equals(box.getPersistentData().get(DiningRoom.KEY))
                && !net.minecraft.world.level.block.ChestBlock.isChestBlockedAt(l,p.store()),"Верните прежний прилавок");
        return (ChestBlockEntity)l.getBlockEntity(p.store());
    }

    private static ServerPlayer buyer(ServerLevel l,Address dest) {
        var actor=l.getServer().getPlayerList().getPlayer(dest.owner);
        return actor!=null && actor.serverLevel()==l && actor.isAlive() && !actor.isSpectator()?actor:null;
    }

    private static MailFunds.Change hand(ServerPlayer recipient,Address dest,Mob mob,ItemStack cargo) {
        if (recipient==null || !dest.owner.equals(recipient.getUUID()) || !mob.onGround()
                || mob.distanceToSqr(recipient)>4 || !mob.hasLineOfSight(recipient)
                || !dest.town.equals(Territory.get(recipient.serverLevel()).townAt(recipient.blockPosition()))
                || !FreeFarmCounter.unclaimed(recipient.serverLevel(),recipient.blockPosition())) return null;
        return room(recipient.getInventory(),cargo,recipient.registryAccess());
    }

    static void advance(ServerLevel l,MailRoutes book,Trip t) {
        if (!MailRescue.ready(l,book,t) || !book.due(t,l.getGameTime())) return;
        t.readyForPickup=false;
        var dest=book.boxes.get(t.to);
        var src=book.boxes.get(t.from);
        var start=t.source(book);
        var roster=SettlementRoster.get(l);
        var town=roster.town(dest.town);
        require(!roster.quarantined() && town!=null,"Проверьте поселение");
        require(t.depot==null || town.core()==t.depot.core().asLong(),"Проверьте адрес фактории");
        if (!dest.free(t.slot()) || !l.hasChunkAt(start) || src!=null && !src.intact(l)
                || t.phase!=Phase.BACK && !dest.intact(l)) {
            if (t.phase==Phase.RESCUE) { t.walk.stop(); t.status="Ждём сверки адреса"; }
            else book.defer(t,l.getGameTime(),"Проверьте адрес отправителя и получателя");
            return;
        }
        PizzaOrders.Run pizza=null;
        if (t.ticket!=null) {
            require(t.ticket.menu().point().owner().equals(town.owner()) && t.ticket.menu().core().asLong()==town.core(),
                    "Проверьте владельца кухни");
            var box=till(l,t);
            if (t.phase==Phase.WAIT) {
                pizza=PizzaOrders.get(l).find(t.ticket);
                require(pizza!=null && pizza.matches(box),"Сверьте заказ в кухне");
                if (!pizza.onTray(box)) { t.status="Ждём готовности блюда"; return; }
                if (pizza.expired(l,box)) { book.cancel(t); return; }
            } else if (t.phase==Phase.OUT && !KitchenTfc.fresh(KitchenReadiness.detached(l,t.cargo))) {
                book.cancel(t);
            }
        }
        if (!shift(l)) { t.walk.stop(); t.status="Ждём смены"; return; }
        t.readyForPickup=true;
        if (t.worker==null && t.phase!=Phase.RESCUE && !book.firstReady(t)) {
            t.status="Ждём очереди на отправку";
            return;
        }
        var a=carrier(l,book,town,t,start,dest.pos);
        if (a==null) {
            t.walk.stop();
            t.status="Ждём свободного курьера или разрешённую подмену";
            if (t.beforePickup() && t.worker!=null) book.defer(t,l.getGameTime(),t.status);
            return;
        }
        t.walk.mailSkill(MailKit.skill(a.mob().getPersistentData()));
        if (t.seal!=null) MailRescue.guard(l,book,t,a.mob());
        if (t.phase==Phase.RESCUE) {
            MailRescue.recover(l,book,t,a);
            return;
        }
        if (t.worker==null) {
            var pickup=t.phase==Phase.COLLECT?dest.pos:start;
            // The flat preview cannot step off an assigned bed. PostRoute owns that first step.
            if (Math.abs(a.mob().getY()-pickup.getY())<=.01 && best(l,a,pickup).stand()==null) {
                book.defer(t,l.getGameTime(),"Нет прохода к месту забора");
                return;
            }
            t.worker=a.binding().worker(); t.job=a.binding().job();
            book.changed();
        }
        t.status="";
        if (t.phase==Phase.COLLECT) {
            if (!t.walk.arrived(l,a,dest.pos)) { waiting(book,t,l.getGameTime()); return; }
            if (t.depot==null?best(l,a,start).stand()==null:!MailReturns.reachable(l,a,t.depot.core())) {
                book.defer(t,l.getGameTime(),"Нет пути к отправителю");
                return;
            }
            t.phase=Phase.BACK;
            t.attempts=0;
            book.changed();
            return;
        }
        if (t.phase==Phase.WAIT) {
            if (!t.walk.arrived(l,a,start)) { waiting(book,t,l.getGameTime()); return; }
            // Check the second leg from the actual pickup point, before touching the tray.
            boolean boxReachable=best(l,a,dest.pos).stand()!=null;
            if (!boxReachable) {
                var recipient=buyer(l,dest);
                var cargo=KitchenReadiness.detached(l,pizza==null?t.cargo:pizza.serving(till(l,t)));
                var near=meeting(l,a,dest,recipient,cargo);
                if ((near==null || near.stand()==null) && hand(recipient,dest,a.mob(),cargo)==null) {
                    book.defer(t,l.getGameTime(),"Нет прохода к получателю");
                    return;
                }
            }
            if (pizza!=null) {
                var ready=pizza;
                var box=till(l,t);
                ready.dispatch(l,box,a.mob(),t);
            }
            t.phase=Phase.OUT;
            t.attempts=0;
            book.changed();
            if (boxReachable) MailBag.tryLoad(l,book,t,a);
            return;
        }
        if (t.phase==Phase.BACK) {
            if (t.depot!=null) {
                if (!MailReturns.arrived(l,a,t)) { waiting(book,t,l.getGameTime()); return; }
                MailReturns.store(book,t);
                return;
            }
            if (!t.walk.arrived(l,a,start)) { t.status="Возврат · проверьте проход"; waiting(book,t,l.getGameTime()); return; }
            if (t.ticket==null) {
                require(src.returned.isEmpty(),"Заберите прежний возврат");
                src.returned=t.cargo;
                src.note="Посылка вернулась";
                dest.note="Посылка вернулась отправителю";
            } else {
                var box=till(l,t);
                var transfer=MailFunds.insert(box,box.getContainerSize(),List.of(t.cargo),book.lookup);
                fence(l,t,".discard");
                t.phase=Phase.HELD;
                book.changed();
                transfer.apply();
                dest.refund(t);
                dest.note="Заказ вернулся в кухню. Заберите резерв";
            }
            book.close(t);
            return;
        }
        var recipient=buyer(l,dest);
        var direct=hand(recipient,dest,a.mob(),t.cargo);
        if (direct==null) {
            if (!t.planned) choose(l,a,t,dest,recipient);
            if (t.meeting!=null) {
                // Pick one rendezvous only. Do not follow a moving or disconnected player.
                if (recipient!=null && t.meeting.equals(recipient.blockPosition()) && t.attempts++<40
                        && room(recipient.getInventory(),t.cargo,recipient.registryAccess())!=null
                        && !t.walk.meet(l,a,t.meeting,t.stand)) return;
                t.walk.stop();
                t.meeting=null; t.stand=null; t.attempts=0;
            }
            if (t.stand==null) {
                t.stand=best(l,a,dest.pos).stand();
                if (t.stand==null) {
                    book.defer(t,l.getGameTime(),"Нет прохода к ящику");
                    return;
                }
            }
            if (t.ticket==null) MailBag.tryLoad(l,book,t,a);
            if (!t.walk.arrived(l,a,dest.pos,t.stand)) { waiting(book,t,l.getGameTime()); return; }
        }
        deliver(l,book,t,dest,direct,recipient,a,town);
    }

    static void waiting(MailRoutes book,Trip t,long now) {
        if (++t.attempts==30) { t.stand=null; t.walk.stop(); }
        if (t.attempts>=90) book.defer(t,now,"Проверьте проход");
    }

    static void fence(ServerLevel l,Trip t,String kind) {
        fence(Restaurant.journal(l),t,kind);
    }

    static void fence(java.nio.file.Path folder,Trip t,String kind) {
        var q=t.ticket;
        RestaurantCounter.verify(folder.resolve(q.order()+"-0.dispatch"),q.buyer()+" "+q.receipt());
        RestaurantCounter.verify(folder.resolve(q.order()+"-0.sale"),null);
        RestaurantCounter.verify(folder.resolve(q.order()+"-0.discard"),null);
        RestaurantCounter.claim(folder,q.order(),0,q.buyer(),q.receipt(),kind);
    }

    private static void deliver(ServerLevel l,MailRoutes book,Trip t,Address dest,MailFunds.Change hand,ServerPlayer actor,
                                CourierAccess access,SettlementRoster.Town town) {
        var payer=access.binding().form();
        require(book.allowed(t) && dest.free(t.slot()) && dest.intact(l) && !t.cargo.isEmpty() && t.phase==Phase.OUT,"Сверьте адрес и груз");
        String note;
        if (t.ticket!=null) {
            require(PizzaSale.labelled(t.cargo,t.id) && KitchenTfc.fresh(KitchenReadiness.detached(l,t.cargo)),
                    "Проверьте чек и свежесть");
            var box=till(l,t);
            ChestBlockEntity treasury=null;
            boolean municipal=payer==SettlementResidency.Form.MUNICIPAL;
            if (municipal) {
                require(town.treasury()!=null && SettlementService.checkEvidence(l,town,false),"Проверьте городскую казну");
                var pos=BlockPos.of(town.treasury());
                require(FreeFarmCounter.unclaimed(l,pos) && !net.minecraft.world.level.block.ChestBlock.isChestBlockedAt(l,pos)
                        && l.getBlockEntity(pos) instanceof ChestBlockEntity,"Откройте доступ к казне");
                treasury=(ChestBlockEntity)l.getBlockEntity(pos);
            } else require(payer==SettlementResidency.Form.PRIVATE,"Сверьте договор курьера");
            var cash=MailFunds.proceeds(box,treasury,t.purse,t.ticket.menu().price(),book.lookup);
            fence(l,t,".sale");
            t.phase=Phase.HELD;
            book.changed();
            cash.apply();
            var receipt=t.ticket.write();
            receipt.putInt("Paid",t.ticket.menu().price());
            receipt.putInt("Delivery",MailFunds.FEE);
            receipt.putString("Carrier",payer.name());
            receipt.putUUID("Courier",t.worker);
            box.getPersistentData().put(PizzaSale.LAST,receipt);
            box.setChanged();
            note="Пицца "+t.ticket.menu().price()+" spur, доставка "+MailFunds.FEE+" spur"+(municipal?" городу":" кухне")+", чек "+t.id;
        } else note="Посылка от "+book.boxes.get(t.from).name+" · "+t.id;
        t.phase=Phase.HELD;
        book.changed();
        handover(book,t,dest,hand);
        MailKit.delivered(access.mob().getPersistentData());
        if (hand!=null) actor.containerMenu.broadcastChanges();
        dest.note=(hand==null?"В ящике · ":"Вручено · ")+note;
        if (t.from!=null) book.boxes.get(t.from).note="Доставлено · "+t.id;
        if (actor!=null) {
            if (t.ticket==null && hand==null) dest.reminded=SettlementService.day(l);
            actor.displayClientMessage(Component.literal(dest.note),false);
        }
    }

    static void handover(MailRoutes book,Trip t,Address dest,MailFunds.Change hand) {
        require(book.trips.get(t.id)==t && book.boxes.get(t.to)==dest && dest.free(t.slot())
                && t.phase==Phase.HELD && !t.cargo.isEmpty(),"Отправление уже выдано или адрес изменился");
        require(book.allowed(t),"Получатель закрыл приём");
        if (hand!=null) hand.apply();
        if (t.slot()==Slot.ORDER) {
            if (hand==null) dest.inbox=t.cargo;
            dest.received=t.id;
            dest.lastSale=t.ticket;
        } else if (hand==null) {
            dest.parcel=t.cargo;
            dest.parcelId=t.id;
            dest.sender=book.boxes.get(t.from).owner;
        }
        book.close(t);
    }
}
