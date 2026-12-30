package frontier;

import frontier.SettlementService.Context;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;

import static frontier.HomeRequest.Action.*;
import static frontier.Territory.require;

/** One signed decision per open map. Never accept a client-supplied bill, address of stock or worker. */
public final class HomeBook {
    private static final String CHANGED="Условия изменились. Обновите страницу";
    private static final List<Direction> FACES=List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST);
    private HomeBook() {}

    record Offer(UUID town,HomeRequest draft,long token,long expires,HomeRequest.Action action,
                 HomeStaff.Terms staff,HomePlan plan,UUID id,HomeBuild.Bid bid,
                 SettlementRoster.Resident person,SettlementRoster.Vacancy job,HomeAssignment.Change change,HomeDelivery.Recall recall,
                 HomeRepair.Offer repair,HomeRelease.Consent consent,HomeRelocation.Agreement agreement) {
        Offer(UUID town,HomeRequest draft,long token,long expires,HomeRequest.Action action,
              HomeStaff.Terms staff,HomePlan plan,UUID id,HomeBuild.Bid bid,
              SettlementRoster.Resident person,SettlementRoster.Vacancy job,HomeAssignment.Change change,
              HomeDelivery.Recall recall,HomeRepair.Offer repair) {
            this(town,draft,token,expires,action,staff,plan,id,bid,person,job,change,recall,repair,null,null);
        }
        Offer(UUID town,HomeRequest draft,long token,long expires,HomeRequest.Action action,
              HomeStaff.Terms staff,HomePlan plan,UUID id,HomeBuild.Bid bid,
              SettlementRoster.Resident person,SettlementRoster.Vacancy job) {
            this(town,draft,token,expires,action,staff,plan,id,bid,person,job,null,null,null);
        }
        boolean matches(HomeRequest q,UUID townId,long now) {
            return town.equals(townId) && token!=0 && token==q.signature() && now<expires
                    && draft.equals(q.with(REVIEW,0)) && (q.action()==action && action!=REVIEW
                    || q.action()==CANCEL && plan!=null && id!=null && person==null && change==null && recall==null && repair==null && (action==SIGN || action==REVIEW));
        }
    }

    public static CompoundTag page(ServerPlayer player,HomeRequest q) {
        var out=new CompoundTag();
        out.putString("Action","HOME_"+q.action().name());
        try {
            require(player.containerMenu instanceof FactoriaCoreMenu,"Откройте книгу");
            var menu=(FactoriaCoreMenu)player.containerMenu;
            var old=menu.homeOffer;
            menu.homeOffer=null;
            require(menu.containerId==q.menu() && menu.stillValid(player),"Подойдите к книге");
            var core=menu.corePos();
            var c=WarehousePlan.access(player,core);
            LandFoundation.validate(c);
            YardLand.discard(player);
            require(q.facing()>=0 && q.facing()<4 && q.wood()>=0 && q.wood()<2
                    && c.level().isInWorldBounds(q.a()) && c.level().isInWorldBounds(q.b()),"Проверьте точки карты");
            if (q.action()!=REVIEW) {
                require(old!=null && old.matches(q,c.town().id(),c.level().getGameTime()),CHANGED);
                apply(c,q,old);
                if (q.action()==REBIND) {
                    out.putBoolean("TreasurySelected",true);
                    out.putString("Funds","Казна "+q.b().toShortString()+" · "+old.staff().replacementFunds()+" spur");
                    out.putString("Status","Новая казна назначена. Монеты остались в своих сундуках");
                }
            } else {
                require(q.signature()==0,CHANGED);
                var token=UUID.randomUUID().getLeastSignificantBits();
                long expires=c.level().getGameTime()+1200;
                var town=c.town().id();
                Offer offer=null;
                if (q.view()==HomeRequest.View.STAFF) {
                    freeBeds(c,out);
                    var terms=HomeStaff.review(c,q,out);
                    if (terms!=null) offer=new Offer(town,q,token,expires,terms.action(),terms,null,null,null,null,null);
                } else if (q.view()==HomeRequest.View.WITHDRAW) {
                    var job=HomeStaff.withdrawal(c,q,out);
                    offer=new Offer(town,q,token,expires,CLOSE_JOB,null,null,null,null,null,job);
                } else offer=site(c,q,out,token,expires);
                if (offer!=null) {
                    out.putLong("Signature",token);
                    out.putString("Next",offer.action().name());
                    menu.homeOffer=offer;
                }
            }
            out.putBoolean("Success",true);
        } catch (IllegalArgumentException|IllegalStateException ex) {
            var reason=ex.getMessage();
            out.putString("Error",reason==null || !reason.matches("(?s).*[А-Яа-яЁё].*")?
                    "Проверьте свободную койку, доступ к сундуку и деньги в казне":reason);
        }
        return out;
    }

    private static void apply(Context c,HomeRequest q,Offer old) {
        var core=c.core().getBlockPos();
        if (old.staff()!=null) {
            require(old.staff().equals(HomeStaff.review(c,q,new CompoundTag())),CHANGED);
            old.staff().apply(c);
            return;
        }
        var land=Territory.get(c.level());
        if (old.id()!=null)
            require(old.plan().equals(land.homes(c.town().id(),c.actor().getUUID()).get(old.id())),CHANGED);
        switch (q.action()) {
            case REHOUSE -> {
                require(q.view()==HomeRequest.View.REHOUSE && old.id()!=null && old.agreement()!=null,CHANGED);
                HomeRelocation.apply(c,old.plan(),old.agreement());
            }
            case RELEASE_HOME -> {
                require(q.view()==HomeRequest.View.RELEASE && old.id()!=null && q.index()==0,CHANGED);
                HomeRelease.apply(c,old.id(),old.consent());
            }
            case CLOSE_JOB -> {
                require(q.view()==HomeRequest.View.WITHDRAW && old.job()!=null
                        && old.job().equals(HomeStaff.withdrawal(c,q,new CompoundTag())),CHANGED);
                SettlementService.closeVacancy(c,old.job().id());
            }
            case BOOK -> HomePlan.reserve(c.actor(),core,old.plan());
            case CANCEL -> {
                require(land.homeOrder(old.id())==null,CHANGED);
                HomePlan.cancel(c.actor(),core,old.id());
            }
            case SIGN -> HomeBuild.send(c,old.id(),old.bid(),builder(c,null,q.index(),null));
            case PAUSE, RESUME, REASSIGN -> {
                var r=land.homeOrder(old.id());
                require(r!=null && old.change()!=null && old.change().action()==q.action(),CHANGED);
                HomeAssignment.apply(c,r,builder(c,r,q.index(),null),old.change());
            }
            case RECALL -> {
                var r=land.homeOrder(old.id());
                require(q.index()==0 && r!=null && r.waiting() && !r.installing,CHANGED);
                if (old.repair()!=null) {
                    var repair=HomeRepair.review(c,r);
                    require(repair.phase()==CourierJob.Phase.RESERVED && repair.shipment()!=null && repair.equals(old.repair()),CHANGED);
                    CourierJob.cancel(c.actor(),repair.shipment());
                } else HomeDelivery.cancel(c,r,old.recall());
            }
            case WRITE_OFF -> {
                var r=land.homeOrder(old.id());
                require(q.index()==0 && r!=null && old.repair()!=null && old.repair().loss(),CHANGED);
                HomeRepair.writeOff(r,CourierJob.book(c.level()),old.repair(),HomeRepair.review(c,r));
            }
            case RESTORE -> {
                var r=land.homeOrder(old.id());
                require(q.index()==0 && r!=null && old.repair()!=null,CHANGED);
                HomeRepair.restore(r,old.repair(),HomeRepair.review(c,r));
            }
            case MOVE -> {
                require(old.person().equals(c.town().resident(old.person().npc()))
                        && old.job().equals(c.town().vacancy(old.job().id())),CHANGED);
                HomeResidence.move(c.actor(),core,old.id(),old.person().npc());
            }
            default -> throw new IllegalStateException(CHANGED);
        }
    }

    /** A road ends at the map marker B. A reserved plan always has priority over the current draft. */
    static HomePlan project(HomeRequest q) {
        var front=FACES.get(q.facing());
        int road=q.view().road()?HomePlan.roadTo(q.a(),front,q.b()):HomePlan.MIN_ROAD;
        return new HomePlan(q.a(),front,q.wood()==0?"oak":"birch",q.view().panes(),road);
    }

    private static void identify(Context c,CompoundTag out,String field,UUID npc) {
        out.putUUID(field,npc);
        var entity=c.level().getEntity(npc);
        if (entity==null || !entity.isAlive()) return;
        var name=entity.getName().getString().replaceAll("[\\p{Cntrl}§]"," ").strip();
        if (!name.isEmpty()) out.putString(field+"Name",name.substring(0,name.offsetByCodePoints(0,
                Math.min(40,name.codePointCount(0,name.length())))));
    }

    private static SettlementRoster.Resident builder(Context c,HomeBuild.Order order,int index,CompoundTag out) {
        var choices=HomeAssignment.choices(c.town(),order);
        if (index<0 || index>choices.size()) {
            require(out!=null,CHANGED);
            out.putInt("Builders",choices.size()+1);
            out.putInt("BuilderIndex",0);
            if (order!=null) {
                identify(c,out,"Current",order.worker());
                out.putBoolean("Paused",order.paused);
            }
            throw new IllegalArgumentException("Список строителей изменился. Выберите исполнителя заново");
        }
        var chosen=index==0?null:choices.get(index-1);
        if (out!=null) {
            out.putInt("Builders",choices.size()+1);
            out.putInt("BuilderIndex",index);
            if (order!=null) {
                identify(c,out,"Current",order.worker());
                out.putBoolean("Paused",order.paused);
            }
            var who=chosen!=null?chosen:order==null?null:c.town().resident(order.worker());
            if (who!=null) {
                identify(c,out,"Builder",who.npc());
                out.putLong("BuilderWork",c.town().vacancy(who.vacancy()).work());
            }
        }
        return chosen;
    }

    private static Offer site(Context c,HomeRequest q,CompoundTag out,long token,long expires) {
        var core=c.core().getBlockPos();
        var town=c.town().id();
        var land=Territory.get(c.level());
        var parcel=land.at(q.a());
        var homes=land.homes(town,c.actor().getUUID());
        UUID id=parcel!=null && homes.containsKey(parcel.id())?parcel.id():null;
        boolean rehouse=q.view()==HomeRequest.View.REHOUSE;
        require(!rehouse || id!=null && land.homeOrder(id)!=null && land.homeOrder(id).complete()
                && HomeResidence.occupant(c.town(),homes.get(id).head())!=null,"Выберите заселённый дом");
        boolean decree=q.view()==HomeRequest.View.RELEASE;
        require(!decree || id!=null && q.index()==0 && land.homeOrder(id)!=null,"Для указа нужен подписанный дом");
        var plan=id==null?project(q):homes.get(id);
        out.putLong("Corner",plan.corner().asLong());
        out.putInt("Facing",FACES.indexOf(plan.front()));
        out.putString("Wood",plan.wood());
        out.putBoolean("Panes",plan.panes());
        out.putInt("Road",plan.road());
        out.putLong("End",plan.end().asLong());
        out.putInt("Total",HomeBuild.total(plan));
        out.putLong("Door",plan.door().asLong());
        out.putLong("Head",plan.head().asLong());
        out.putLong("Approach",plan.approach().asLong());
        out.putBoolean("Yard",YardLand.registered(c.level(),core)!=null);
        out.putBoolean("Second",YardGrowth.limit(c)==Territory.SECOND_LIMIT);
        var bill=new ListTag();
        plan.bill().forEach((item,n)->{
            var row=new CompoundTag();
            row.putString("Item",item);
            row.putInt("Count",n);
            bill.add(row);
        });
        out.put("Bill",bill);
        if (id==null) {
            var survey=HomePlan.preview(c.actor(),core,plan);
            if (!survey.clear()) {
                var issues=survey.conflicts();
                int index=Math.floorMod(q.index(),issues.size());
                out.putInt("Choices",issues.size());
                out.putInt("Selected",index);
                out.putLongArray("Conflicts",issues.stream().mapToLong(i->i.pos().asLong()).toArray());
                out.putString("Status",issues.get(index).describe());
                return null;
            }
            out.putString("Status","Место свободно. Бронь без оплаты");
            return new Offer(town,q,token,expires,BOOK,null,plan,null,null,null,null);
        }
        out.putUUID("Booking",id);
        var order=land.homeOrder(id);
        if (order==null) {
            out.putBoolean("Cancel",true);
            HomeBuild.Bid bid=null;
            try {
                bid=HomeBuild.quote(c,id,builder(c,null,q.index(),out));
                identify(c,out,"Builder",bid.worker());
                out.putLong("BuilderWork",bid.chest().asLong());
                out.putLong("Work",bid.chest().asLong());
                out.putInt("Local",bid.local());
                out.putInt("Shipment",bid.delivery());
                out.putInt("Missing",bid.deficit());
                out.putInt("Wage",bid.wage());
                out.putInt("Durability",bid.uses());
                for (var tag:bill) {
                    var row=(CompoundTag)tag;
                    var item=row.getString("Item");
                    int count=row.getInt("Count"),missing=bid.missing().getOrDefault(item,0);
                    int transit=bid.supply().trips().stream().filter(t->t.item().equals(item)).mapToInt(HomeSupply.Trip::count).sum();
                    row.putInt("Remaining",count);
                    row.putInt("Stock",count-missing-transit);
                    row.putInt("Transit",transit);
                    row.putInt("Missing",missing);
                }
                out.putString("Status",bid.summary());
            } catch (IllegalStateException|IllegalArgumentException blocked) {
                out.putString("Status",String.valueOf(blocked.getMessage()));
            }
            return new Offer(town,q,token,expires,bid!=null && bid.missing().isEmpty()?SIGN:REVIEW,null,plan,id,bid,null,null);
        }
        out.putInt("Done",order.done());
        out.putLong("Work",order.chest.asLong());
        out.putString("Status",HomeBuild.status(c,id));
        if (decree) {
            var consent=HomeRelease.review(c,id);
            out.putBoolean("Complete",order.complete());
            out.putString("Status",(order.complete()?"Пустой дом":"Остановить заказ "+order.done()+"/"+order.total)
                    +" · участок "+id.toString().substring(0,8)+" · "+parcel.cells().size()+" клеток"
                    +(consent.registered()?" · снять койку с учёта":"")+" · расчистка вручную");
            return new Offer(town,q,token,expires,RELEASE_HOME,null,plan,id,null,null,null,null,null,null,consent,null);
        }
        out.putBoolean("SignedHome",!rehouse);
        if (!order.complete()) {
            SettlementRoster.Resident selected;
            try { selected=builder(c,order,q.index(),out); }
            catch (IllegalArgumentException stale) {
                out.putString("Status",stale.getMessage());
                return null;
            }
            var action=selected==null?(order.paused?RESUME:PAUSE):REASSIGN;
            if (order.installing) return null;
            try {
                var level=c.level();
                require(level.hasChunkAt(order.chest),"Загрузите место рабочего сундука · "+order.chest.toShortString());
                require(!level.isEmptyBlock(order.chest),"Поставьте пустой одиночный сундук на прежнее место · "
                        +order.chest.toShortString()+" · затем подтвердите восстановление");
                if (level.getBlockEntity(order.chest) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity box
                        && box.getPersistentData().contains(HomeRepair.KEY)) {
                    var repair=HomeRepair.review(c,order);
                    require(selected==null,"Вернитесь к текущему строителю для восстановления сундука");
                    var shipment=HomeDelivery.shipment(order,CourierJob.book(level));
                    // A missing receiver cannot accept the disputed load or an outstanding reservation.
                    boolean loss=repair.loss() || shipment!=null && shipment.homeLoss();
                    var phase=repair.phase()==CourierJob.Phase.RESERVED?CourierJob.Phase.CANCELLED:repair.phase();
                    HomeDelivery.remaining(order,plan,box,phase,bill,HomeAssignment.needsReceiver(c.town(),
                            SettlementPayroll.get(level),order,SettlementService.day(level)),loss);
                    if (repair.shipment()!=null) {
                        out.putUUID("ShipmentId",repair.shipment());
                        out.putString("ShipmentPhase",repair.phase().name());
                        if (repair.loss()) {
                            var trip=order.supply.trips().get(order.shipped);
                            out.putInt("ShipmentCount",trip.count());
                            out.putString("ShipmentItem",trip.item());
                            out.putString("Status","Квитанция утрачена. Списание без возврата. Затем подтвердите восстановление сундука");
                            return new Offer(town,q,token,expires,WRITE_OFF,null,plan,id,null,null,null,null,null,repair);
                        }
                        out.putString("Status","Груз ещё на складе. Отзовите бронь, затем восстановите сундук");
                        return new Offer(town,q,token,expires,RECALL,null,plan,id,null,null,null,null,null,repair);
                    }
                    out.putString("Status","Новый сундук · "+order.chest.toShortString()
                            +" · подтвердите восстановление, затем верните молот и материалы");
                    return new Offer(town,q,token,expires,RESTORE,null,plan,id,null,null,null,null,null,repair);
                }
                var recall=HomeDelivery.review(c,order,plan,bill,out);
                if (order.waiting()) {
                    if (selected!=null || recall==null) return null;
                    return new Offer(town,q,token,expires,RECALL,null,plan,id,null,null,null,null,recall,null);
                }
                var change=HomeAssignment.review(c,order,selected,action);
                if (action==PAUSE) out.putBoolean("CanPause",true);
                if (action==RESUME) out.putBoolean("CanResume",true);
                return new Offer(town,q,token,expires,action,null,plan,id,null,null,null,change,null,null);
            } catch (IllegalArgumentException|IllegalStateException unavailable) {
                out.putString("Status",order.done()+"/"+order.total+" · "+unavailable.getMessage());
                return null;
            }
        }
        out.putBoolean("Complete",true);
        var who=HomeResidence.occupant(c.town(),plan.head());
        if (who!=null) {
            out.putUUID("Occupant",who);
            var residence=c.town().residence(who);
            var free=HomeResidence.freeBeds(c);
            var targets=HomeRelocation.targets(c,residence,free);
            out.putLong("JobSite",residence.work());
            boolean ask=residence.form()!=SettlementResidency.Form.MUNICIPAL;
            out.putBoolean("Ask",ask);
            if (rehouse) {
                require(!targets.isEmpty(),"Подходящая койка больше недоступна");
                int selected=Math.floorMod(q.index(),targets.size());
                var head=targets.get(selected);
                out.putInt("Choices",targets.size());
                out.putInt("Selected",selected);
                out.putLong("TargetBed",head.asLong());
                out.putString("Tenant",describe(c,who));
                HomeRelocation.Agreement answer;
                try { answer=HomeRelocation.review(c,plan,residence,head); }
                catch (IllegalArgumentException|IllegalStateException unavailable) {
                    var reason=unavailable.getMessage();
                    out.putString("Status",reason!=null && reason.matches("(?s).*[А-Яа-яЁё].*")?reason:
                            "Проверьте доступ к койке и месту работы");
                    return null;
                }
                out.putString("Status",ask?"Согласен. Путь до работы и обратно · "+answer.before()+" → "+answer.after()
                        :"Путь до работы и обратно · "+answer.after()+". Договор сохраняется");
                return new Offer(town,q,token,expires,REHOUSE,null,plan,id,null,null,null,null,null,null,null,answer);
            }
            out.putBoolean("CanRehouse",!targets.isEmpty());
            out.putLongArray("FreeBeds",free.stream().mapToLong(BlockPos::asLong).toArray());
            var mob=c.level().getEntity(who);
            String at=mob==null || !mob.isAlive()?"Местоположение неизвестно":
                    mob.blockPosition().equals(plan.room())?"У койки":
                    mob.blockPosition().distManhattan(BlockPos.of(residence.work()))==1
                    ?"На рабочем месте":"Сейчас у "+mob.blockPosition().toShortString();
            out.putString("Status","Здесь живёт "+describe(c,who)+". "+at+
                    (ask && targets.isEmpty()?"\nВнесите койку другого сданного дома через «Наём» и откройте дверь."
                    :!free.isEmpty()?"\nМожно пригласить следующего работника.":""));
            return null;
        }
        if (c.town().homes().contains(plan.head().asLong()) && !c.town().freeHome(plan.head().asLong())) {
            out.putString("Status",HomeRelease.reservation(c.town(),plan.head().asLong()));
            return null;
        }
        var choices=HomeResidence.candidates(c.town());
        if (choices.isEmpty()) {
            out.putString("Status","Комната свободна. Наймите работника");
            return null;
        }
        int index=Math.floorMod(q.index(),choices.size());
        var person=choices.get(index);
        var job=c.town().vacancy(person.vacancy());
        require(job!=null,CHANGED);
        out.putInt("Choices",choices.size());
        out.putInt("Selected",index);
        out.putUUID("Candidate",person.npc());
        try { HomeResidence.review(c,id,person.npc()); }
        catch (IllegalStateException|IllegalArgumentException blocked) {
            out.putString("Status",describe(c,person.npc())+" · "+blocked.getMessage());
            return null;
        }
        out.putString("Status",describe(c,person.npc())+" · освободит койку "+BlockPos.of(job.bed()).toShortString());
        return new Offer(town,q,token,expires,MOVE,null,plan,id,null,person,job);
    }

    private static void freeBeds(Context c,CompoundTag out) {
        out.putLongArray("FreeBeds",HomeResidence.freeBeds(c).stream().mapToLong(BlockPos::asLong).toArray());
    }

    private static String describe(Context c,UUID npc) {
        var r=c.town().resident(npc);
        var v=r==null?null:c.town().vacancy(r.vacancy());
        String role;
        if (v!=null) role=SettlementRoles.get().labels().getOrDefault(v.role(),v.role());
        else {
            var person=c.town().residence(npc);
            require(person!=null,CHANGED);
            role=person.form()==SettlementResidency.Form.INDEPENDENT?"Фермер":PrivatePayroll.privateTitle(person.profession());
        }
        return role+" "+npc.toString().substring(0,8);
    }
}
