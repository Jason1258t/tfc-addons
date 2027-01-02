package frontier;

import java.util.*;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.MailRoutes.*;
import static frontier.Territory.require;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MailMenu {
    private MailMenu() {}
    record Offer(UUID nonce,String world,long until,BlockPos pos,UUID seal,String action,UUID target,CompoundTag item,int page,
                         SettlementResidency.Person employee,UUID cart) {}
    static final class Page {
        private final Map<UUID,Offer> actions=new HashMap<>();
        void add(Offer offer) { actions.put(offer.nonce,offer); }
        Offer take(UUID nonce) {
            var offer=actions.get(nonce);
            if (offer==null) throw new IllegalArgumentException(OLD);
            actions.clear();
            return offer;
        }
    }
    private static final Map<ServerPlayer,Page> pages=new WeakHashMap<>();
    private static Page page(ServerPlayer actor) { return pages.computeIfAbsent(actor,key->new Page()); }
    private static final String OLD="Обновите меню у своего ящика";

    private static MailboxBlock.Box physical(ServerPlayer actor,BlockPos p) {
        var l=actor.serverLevel();
        require(actor.isAlive() && !actor.isSpectator() && actor.mayBuild() && actor.distanceToSqr(p.getCenter())<=36
                && l.hasChunkAt(p) && l.mayInteract(actor,p) && CourierAccess.permitted(l,actor,new BlockPos[]{p})
                && l.getBlockEntity(p) instanceof MailboxBlock.Box b && !b.isRemoved()
                && b.seal!=null && actor.getUUID().equals(b.owner),"Подойдите к своему почтовому ящику");
        return (MailboxBlock.Box)l.getBlockEntity(p);
    }

    private static Component button(ServerPlayer a,MailboxBlock.Box box,String label,String action,UUID target,ItemStack item) {
        return button(a,box,label,action,target,item,0);
    }
    private static Component button(ServerPlayer a,MailboxBlock.Box box,String label,String action,UUID target,ItemStack item,int page) {
        return button(a,box,Component.literal(label),action,target,item,page,null);
    }
    private static Component button(ServerPlayer a,MailboxBlock.Box box,Component label,String action,UUID target,
                                    ItemStack item,int page,SettlementResidency.Person employee) {
        return button(a,box,label,action,target,item,page,employee,null);
    }
    private static Component button(ServerPlayer a,MailboxBlock.Box box,Component label,String action,UUID target,
                                    ItemStack item,int page,SettlementResidency.Person employee,UUID cart) {
        var l=a.serverLevel();
        var o=new Offer(UUID.randomUUID(),l.dimension().location().toString(),l.getGameTime()+1200,box.getBlockPos(),
                box.seal,action,target,item==null?null:(CompoundTag)item.save(l.registryAccess()),page,employee,cart);
        page(a).add(o);
        return Component.literal(" [").append(SupperMenu.click(label,"/frontier-mail "+o.nonce())).append("]");
    }

    static boolean sendable(ItemStack s) {
        return !s.isEmpty() && s.getCount()<=s.getMaxStackSize() && !s.has(DataComponents.CONTAINER)
                && !s.has(DataComponents.BUNDLE_CONTENTS) && !s.has(DataComponents.BLOCK_ENTITY_DATA)
                && !s.has(DataComponents.CUSTOM_DATA) && s.getItem().canFitInsideContainerItems();
    }

    private static final int PAGE=5;
    private static void settings(ServerPlayer actor,MailboxBlock.Box box,MailRoutes book,Address own,int page) {
        pages.remove(actor);
        var text=Component.literal("Приём посылок · "+own.rules.mode().label+"\nЗаказы принимаются всегда. Запрет действует и на посылки в пути.\n");
        for (var mode:MailRules.Mode.values()) {
            if (mode!=own.rules.mode()) text.append(button(actor,box,mode.label,"mode_"+mode.name(),null,null,page));
        }
        var names=new LinkedHashMap<UUID,String>();
        for (var a:book.boxes.values()) if (own!=a && own.town.equals(a.town)) names.put(a.owner,a.name);
        own.rules.list(names);
        int start=Math.min(page,Math.max(0,(names.size()-1)/PAGE))*PAGE;
        int i=0;
        for (var e:names.entrySet()) {
            if (i++<start) continue;
            if (i>start+PAGE) break;
            var id=e.getKey();
            var relation=own.rules.relation(id);
            text.append("\n"+e.getValue()+(relation==MailRules.Relation.BLOCK?" · запрещён":
                    relation==MailRules.Relation.TRUST?" · доверенный":""));
            if (book.address(id,own.town)!=null) {
                if (relation!=MailRules.Relation.TRUST)
                    text.append(button(actor,box,"Доверять","trust",id,null,start/PAGE));
                if (relation!=MailRules.Relation.BLOCK)
                    text.append(button(actor,box,"В чёрный список","block",id,null,start/PAGE));
            }
            if (relation!=null) text.append(button(actor,box,"Сбросить","reset",id,null,start/PAGE));
        }
        text.append("\n");
        if (start>0) text.append(button(actor,box,"Назад","settings",null,null,start/PAGE-1));
        if (start+PAGE<names.size()) text.append(button(actor,box,"Дальше","settings",null,null,start/PAGE+1));
        text.append(button(actor,box,"К ящику","view",null,null));
        actor.displayClientMessage(text,false);
    }

    private static Mob nearby(ServerPlayer actor,SettlementRoster.Town town,UUID id) {
        var l=actor.serverLevel();
        if (!(l.getEntity(id) instanceof Mob mob) || !mob.isAlive() || mob.isRemoved() || mob.isPassenger()
                || mob.distanceToSqr(actor)>36 || !actor.hasLineOfSight(mob)
                || !CourierAccess.permitted(l,actor,new BlockPos[]{mob.blockPosition()})) return null;
        var found=EasyNpcBridge.find(id,l);
        return found.ok() && found.handle()!=null && EasyNpcBridge.entity(found.handle())==mob
                && EasyNpcBridge.owned(SettlementService.identity(l,town,id),l,found.handle())?mob:null;
    }

    private static void equip(ServerPlayer actor,SettlementRoster.Town town,Offer o) {
        var l=actor.serverLevel();
        var p=town.residence(o.target);
        require(MailStaff.eligible(p,town.owner()) && p.equals(o.employee),OLD);
        MailStaff.requireIdle(CourierJob.pending(l,o.target),WarehouseVisit.pending(l,o.target) || LandDevelopment.pending(l,o.target),
                KeeperLunch.pending(l,o.target) || MunicipalLunch.pending(l,o.target));
        var mob=nearby(actor,town,o.target);
        require(mob!=null,"Подойдите к работнику и своему ящику");
        var inv=MailKit.inventory(mob);
        require(inv!=null,OLD);
        boolean give=o.action.equals("equip");
        var held=actor.getMainHandItem();
        var item=give?held:inv.getItem(26);
        require(!item.isEmpty() && o.item.equals(item.save(l.registryAccess())),OLD);
        var result=MailKit.exchange(inv,mob.getPersistentData(),actor.getUUID(),held,give);
        actor.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,result);
        actor.containerMenu.broadcastChanges();
    }

    private static void staff(ServerPlayer actor,MailboxBlock.Box box,MailRoutes book,Address own,Offer o) {
        var l=actor.serverLevel();
        var roster=SettlementRoster.get(l);
        var town=roster.town(own.town);
        require(!roster.quarantined() && town!=null && actor.getUUID().equals(town.owner()) && own.intact(l),OLD);
        var staff=own.staff;
        switch (o.action) {
            case "courier","keeper" -> {
                MailStaff.transfer(actor,town,o.employee,o.action.equals("courier")?PrivatePayroll.COURIER:PrivatePayroll.ROLE);
                if (staff.posted.remove(o.target)) book.changed();
            }
            case "equip","unequip" -> equip(actor,town,o);
            case "hitch","unhitch" -> PostalHitch.apply(actor,town,o);
            case "unpost" -> {
                require(!MailRoutes.pending(l,o.target) && staff.posted.remove(o.target),OLD);
                book.changed();
            }
            case "relief_on","relief_off" -> {
                staff.relief=o.action.equals("relief_on");
                book.changed();
            }
        }
        var names=new LinkedHashSet<UUID>();
        for (var p:town.residences()) if (MailStaff.eligible(p,town.owner())) names.add(p.npc());
        names.addAll(staff.posted);
        var text=Component.translatable("frontier.mail.staff").append("\n");
        text.append(button(actor,box,staff.relief?"Запретить подмену":"Разрешить подмену",
                staff.relief?"relief_off":"relief_on",null,null,o.page));
        int start=Math.min(o.page,Math.max(0,names.size()-1)/PAGE)*PAGE;
        int i=0;
        for (var id:names) {
            if (i++<start) continue;
            if (i>start+PAGE) break;
            var p=town.residence(id);
            if (!MailStaff.eligible(p,town.owner())) {
                text.append("\nДоговор закрыт · "+id.toString().substring(0,8));
            } else {
                boolean courier=PrivatePayroll.COURIER.equals(p.profession());
                text.append(p.form()==SettlementResidency.Form.PRIVATE?"\nКухня · ":"\nГород · ")
                        .append(MailStaff.name(p.profession())).append(" · "+BlockPos.of(p.work()).toShortString())
                        .append(button(actor,box,courier?Component.translatable("frontier.mail.to_keeper")
                                :Component.translatable("frontier.mail.to_courier"),courier?"keeper":"courier",id,null,start/PAGE,p));
                var mob=nearby(actor,town,id);
                if (courier && mob!=null) {
                    var attached=PostalHitch.preview(actor,mob,false);
                    var cart=attached==null?PostalHitch.preview(actor,mob,true):attached;
                    if (cart!=null) {
                        var label=attached==null?Component.translatable("frontier.mail.hitch")
                                :Component.translatable("frontier.mail.unhitch");
                        text.append(button(actor,box,label,attached==null?"hitch":"unhitch",id,null,start/PAGE,p,cart));
                    }
                }
                var inv=mob==null?null:MailKit.inventory(mob);
                if (inv!=null) {
                    var held=actor.getMainHandItem();
                    var gear=inv.getItem(26);
                    text.append(" · опыт "+MailKit.skill(mob.getPersistentData())+"/20");
                    if (gear.isEmpty() && MailKit.wearable(held)!=MailKit.Kind.HANDS)
                        text.append(button(actor,box,Component.literal("Выдать снаряжение"),"equip",id,held,start/PAGE,p));
                    if (!gear.isEmpty() && MailKit.issued(mob.getPersistentData(),actor.getUUID()))
                        text.append(button(actor,box,Component.literal("Забрать снаряжение"),"unequip",id,gear,start/PAGE,p));
                }
            }
            if (staff.posted.contains(id))
                text.append(button(actor,box,"Снять старое назначение","unpost",id,null,start/PAGE));
        }
        if (start>0) text.append(button(actor,box,"Назад","staff",null,null,start/PAGE-1));
        if (start+PAGE<names.size()) text.append(button(actor,box,"Дальше","staff",null,null,start/PAGE+1));
        text.append(button(actor,box,"К ящику","view",null,null));
        actor.displayClientMessage(text,false);
    }

    static void open(ServerPlayer actor,BlockPos pos) { open(actor,pos,0); }

    private static void open(ServerPlayer actor,BlockPos pos,int page) {
        pages.remove(actor);
        try {
            var box=physical(actor,pos);
            var mail=MailRoutes.get(actor.serverLevel());
            mail.mutable();
            var own=mail.boxes.get(box.seal);
            var text=Component.literal("Почта · "+pos.toShortString());
            if (own==null) {
                text.append("\nПолучайте заказы и отправляйте вещи по поселению. Адресатам видно ваше имя.")
                        .append(button(actor,box,"Подключить ящик","register",null,null));
            } else {
                require(own.pos.equals(pos) && own.owner.equals(actor.getUUID()),OLD);
                var order=mail.incoming(own.seal,Slot.ORDER);
                var parcel=mail.incoming(own.seal,Slot.PARCEL);
                var out=mail.outgoing(own.seal);
                if (!own.note.isBlank()) text.append("\n"+own.note);
                text.append("\nЗаказ · ");
                if (order!=null) {
                    text.append(order.label()+" · резерв "+order.total()+" spur");
                    if (order.phase==Phase.WAIT) text.append(button(actor,box,"Снять доставку, оставить самовывоз","cancel",order.id,null));
                } else if (!own.inbox.isEmpty()) {
                    text.append(own.inbox.getHoverName()).append(button(actor,box,"Забрать заказ","receive",own.received,own.inbox));
                } else if (!own.refund.isEmpty()) {
                    text.append(button(actor,box,"Вернуть монеты","refund",own.refundTicket.receipt(),null));
                } else text.append("свободно");
                if (own.lastSale!=null) text.append("\nПоследний чек · "+own.lastSale.receipt()
                        +" · "+own.lastSale.menu().price()+" + "+MailFunds.FEE+" spur");
                text.append("\nПосылка · ");
                if (parcel!=null) {
                    text.append(parcel.label()+(parcel.depot!=null?" · в факторию":" · от "+mail.boxes.get(parcel.from).name));
                    if (parcel.phase==Phase.COLLECT)
                        text.append(button(actor,box,"Оставить в ящике","keep",parcel.id,null));
                }
                else if (!own.parcel.isEmpty()) {
                    text.append(own.parcel.getHoverName()).append(" × "+own.parcel.getCount());
                    var src=own.sender==null?null:mail.address(own.sender,own.town);
                    if (src!=null) text.append(" · от "+src.name);
                    text.append(button(actor,box,"Забрать посылку","parcel",own.parcelId,own.parcel));
                    if (own.declining) text.append(" · ждёт возврата")
                            .append(button(actor,box,"Оставить в ящике","keep",own.parcelId,null));
                    else if (own.sender!=null) text.append(button(actor,box,"Отказаться","decline",own.parcelId,own.parcel));
                }
                else text.append("свободно");
                text.append("\nПриём · "+own.rules.mode().label).append(button(actor,box,"Настроить","settings",null,null));
                if (out!=null) {
                    text.append("\nИсходящее · "+mail.boxes.get(out.to).name+" · "+out.label());
                    if (out.phase==Phase.WAIT || out.phase==Phase.OUT)
                        text.append(button(actor,box,"Вернуть отправителю","cancel",out.id,null));
                } else if (!own.returned.isEmpty()) {
                    text.append(button(actor,box,"Забрать возврат","return",null,own.returned));
                } else {
                    var item=actor.getMainHandItem();
                    if (item.isEmpty()) text.append("\nДля отправки нажмите по ящику с вещью в основной руке.");
                    else if (!sendable(item)) text.append("\nВыберите обычную стопку без вложенного инвентаря и служебных меток.");
                    else {
                        text.append("\nОтправить ").append(item.getHoverName()).append(" × "+item.getCount()).append(" · вся стопка");
                        int count=0;
                        for (var dest:mail.boxes.values()) {
                            if (!dest.town.equals(own.town) || dest==own || !mail.available(dest,Slot.PARCEL)
                                    || !dest.rules.accepts(own.owner) || dest.pos.getY()!=own.pos.getY()) continue;
                            if (count>=page*PAGE && count<(page+1)*PAGE)
                                text.append(button(actor,box,dest.name,"send",dest.seal,item));
                            count++;
                        }
                        if (count==0) text.append(" · нет доступных адресов на этой высоте");
                        if (page>0) text.append(button(actor,box,"Назад","view",null,null,page-1));
                        if (count>(page+1)*PAGE) text.append(button(actor,box,"Дальше","view",null,null,page+1));
                    }
                }
                var town=SettlementRoster.get(actor.serverLevel()).town(own.town);
                if (town!=null && own.owner.equals(town.owner())) text.append(button(actor,box,"Курьеры","staff",null,null));
                text.append(button(actor,box,"Обновить","view",null,null));
                if (order==null && parcel==null && out==null && own.free() && own.returned.isEmpty()) {
                    text.append(button(actor,box,"Отключить","remove",null,null));
                    if (town!=null && mail.boxes.values().stream().anyMatch(a->own.owner.equals(a.sender) && own.town.equals(a.town)))
                        text.append(button(actor,box,"Уезжаю · отключить, возвраты в факторию","depart",town.id(),null));
                }
            }
            actor.displayClientMessage(text,false);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            actor.displayClientMessage(Component.literal("Почта · "+failure.getMessage()),false);
        }
    }

    private static MailReturns.Depot depot(ServerPlayer actor,BlockPos pos) {
        var l=actor.serverLevel();
        var roster=SettlementRoster.get(l);
        var town=roster.town(pos.asLong());
        require(actor.isAlive() && !actor.isSpectator() && actor.mayBuild() && actor.distanceToSqr(pos.getCenter())<=36
                && l.hasChunkAt(pos) && l.mayInteract(actor,pos) && CourierAccess.permitted(l,actor,new BlockPos[]{pos})
                && !roster.quarantined() && town!=null && l.getBlockEntity(pos) instanceof FactoriaCoreBlockEntity be
                && !be.isRemoved() && be.isFormed() && town.owner().equals(be.owner()),"Подойдите к действующей фактории");
        return new MailReturns.Depot(actor.getUUID(),town.id(),pos);
    }

    static void offerReturn(ServerPlayer actor,BlockPos pos) {
        var l=actor.serverLevel();
        var mail=MailRoutes.get(l);
        if (mail.quarantined() || mail.returnsAtCore.isEmpty()) return;
        MailReturns.Depot claimant;
        try { claimant=depot(actor,pos); }
        catch (IllegalArgumentException | IllegalStateException unavailable) { return; }
        for (var entry:mail.returnsAtCore.entrySet()) {
            if (!entry.getValue().depot().equals(claimant)) continue;
            var item=entry.getValue().cargo();
            var o=new Offer(UUID.randomUUID(),l.dimension().location().toString(),l.getGameTime()+1200,pos,
                    claimant.town(),"depot",entry.getKey(),null,0,null,null);
            pages.remove(actor);
            page(actor).add(o);
            actor.displayClientMessage(Component.literal("Возврат · ").append(item.getHoverName())
                    .append(" × "+item.getCount()+" ").append(SupperMenu.click(Component.literal("[Забрать в фактории]"),
                            "/frontier-mail "+o.nonce())),false);
            return;
        }
    }

    private static void act(ServerPlayer actor,UUID nonce) {
        var l=actor.serverLevel();
        var o=page(actor).take(nonce);
        require(o.world.equals(l.dimension().location().toString()) && l.getGameTime()<o.until,OLD);
        if (o.action.equals("depot")) {
            var claimant=depot(actor,o.pos);
            require(claimant.town().equals(o.seal),"Сверьте поселение");
            MailReturns.claim(MailRoutes.get(l),claimant,o.target,actor.getInventory());
            actor.containerMenu.broadcastChanges();
            actor.displayClientMessage(Component.literal("Возврат получен · "+o.target),false);
            offerReturn(actor,o.pos);
            return;
        }
        var box=physical(actor,o.pos);
        require(o.seal.equals(box.seal),OLD);
        var mail=MailRoutes.get(l);
        mail.mutable();
        var own=mail.boxes.get(o.seal);
        if (o.action.equals("register")) {
            var id=Territory.get(l).townAt(o.pos);
            var town=id==null?null:SettlementRoster.get(l).town(id);
            require(town!=null && !SettlementRoster.get(l).quarantined() && land(l,o.pos,actor.getUUID())
                    && o.pos.distManhattan(BlockPos.of(town.core()).atY(o.pos.getY()))<=48
                    && Math.abs(BlockPos.of(town.core()).getY()-o.pos.getY())<=32,
                    "Поставьте ящик в границах поселения на своём участке или свободном месте рядом с дорогой");
            require(FreeFarmCounter.unclaimed(l,o.pos),"Для курьера нужен ящик за пределами привата FTB Chunks");
            mail.reconnect(new Address(o.seal,actor.getUUID(),id,o.pos,actor.getGameProfile().getName()));
        } else {
            require(own!=null && own.owner.equals(actor.getUUID()) && o.pos.equals(own.pos),OLD);
            switch (o.action) {
                case "staff","courier","keeper","equip","unequip","hitch","unhitch","unpost","relief_on","relief_off" -> {
                    staff(actor,box,mail,own,o);
                    return;
                }
                case "settings","mode_ALL","mode_TRUSTED","mode_ORDERS","block","trust","reset" -> {
                    if (o.action.startsWith("mode_")) mail.mode(own,MailRules.Mode.valueOf(o.action.substring(5)));
                    else if (!o.action.equals("settings")) mail.contact(own,o.target,switch (o.action) {
                        case "trust" -> MailRules.Relation.TRUST;
                        case "block" -> MailRules.Relation.BLOCK;
                        default -> null;
                    });
                    settings(actor,box,mail,own,o.page);
                    return;
                }
                case "send" -> {
                    var item=actor.getMainHandItem();
                    var dest=mail.boxes.get(o.target);
                    mail.checkDestination(dest,own.pos,Slot.PARCEL);
                    require(own.intact(l) && dest.intact(l) && own.town.equals(dest.town) && sendable(item)
                            && o.item.equals(item.save(l.registryAccess())),OLD);
                    var t=new Trip(UUID.randomUUID(),own.seal,dest.seal,null,List.of(),item.copy());
                    mail.add(t);
                    actor.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                    actor.containerMenu.broadcastChanges();
                    own.note="Отправление принято · "+t.id;
                }
                case "decline" -> {
                    require(own.intact(l) && !own.parcel.isEmpty() && o.item.equals(own.parcel.save(l.registryAccess())),OLD);
                    mail.decline(own,o.target);
                }
                case "keep" -> {
                    require(own.intact(l),OLD);
                    mail.keep(own,o.target);
                }
                case "cancel" -> {
                    var t=mail.trips.get(o.target);
                    require(t!=null && (own.seal.equals(t.from) && (t.phase==Phase.WAIT || t.phase==Phase.OUT) || t.ticket!=null && own.seal.equals(t.to) && t.phase==Phase.WAIT),OLD);
                    mail.cancel(t);
                }
                case "receive","parcel","return","refund" -> {
                    boolean refund=o.action.equals("refund"),back=o.action.equals("return");
                    var slot=o.action.equals("parcel")?Slot.PARCEL:Slot.ORDER;
                    var item=back?own.returned:own.contents(slot);
                    require(refund?!own.refund.isEmpty() && own.refundTicket.receipt().equals(o.target):!item.isEmpty() && o.item.equals(item.save(l.registryAccess()))
                            && (back || Objects.equals(o.target,own.receipt(slot))),OLD);
                    var add=MailFunds.insert(actor.getInventory(),36,refund?own.refund:List.of(item),mail.lookup);
                    add.apply();
                    if (refund) { own.refund=List.of(); own.refundTicket=null; }
                    else if (back) own.returned=ItemStack.EMPTY;
                    else own.clear(slot);
                    own.note=refund?"Резерв возвращён":"Получено";
                    mail.changed();
                    actor.containerMenu.broadcastChanges();
                }
                case "depart" -> {
                    var roster=SettlementRoster.get(l);
                    var town=roster.town(own.town);
                    require(own.intact(l) && !roster.quarantined() && town!=null && own.town.equals(o.target),OLD);
                    MailReturns.depart(mail,own,BlockPos.of(town.core()));
                    actor.displayClientMessage(Component.literal("За возвратом нажмите с приседанием на ядро этой фактории"),false);
                }
                case "remove" -> mail.remove(own);
                case "view" -> {}
                default -> throw new IllegalArgumentException(OLD);
            }
        }
        open(actor,o.pos,o.page);
    }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-mail").then(Commands.argument("id",UuidArgument.uuid())
                .executes(c->{
                    var actor=c.getSource().getPlayerOrException();
                    try { act(actor,UuidArgument.getUuid(c,"id")); return 1; }
                    catch (IllegalArgumentException | IllegalStateException refused) {
                        c.getSource().sendFailure(Component.literal("Почта · "+refused.getMessage()));
                        return 0;
                    }
                })));
    }
}
