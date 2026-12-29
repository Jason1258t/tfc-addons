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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.MailRoutes.*;
import static frontier.Territory.require;

@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MailMenu {
    private MailMenu() {}
    private record Offer(UUID nonce,String world,long until,BlockPos pos,UUID seal,String action,UUID target,CompoundTag item) {}
    private static final Map<ServerPlayer,List<Offer>> pages=new WeakHashMap<>();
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
        var l=a.serverLevel();
        var o=new Offer(UUID.randomUUID(),l.dimension().location().toString(),l.getGameTime()+1200,box.getBlockPos(),
                box.seal,action,target,item==null?null:(CompoundTag)item.save(l.registryAccess()));
        pages.get(a).add(o);
        return SupperMenu.click(label,"/frontier-mail "+o.nonce());
    }

    static boolean sendable(ItemStack s) {
        return !s.isEmpty() && s.getCount()<=s.getMaxStackSize() && !s.has(DataComponents.CONTAINER)
                && !s.has(DataComponents.BUNDLE_CONTENTS) && !s.has(DataComponents.BLOCK_ENTITY_DATA)
                && !s.has(DataComponents.CUSTOM_DATA) && s.getItem().canFitInsideContainerItems();
    }

    static void open(ServerPlayer actor,BlockPos pos) {
        pages.put(actor,new ArrayList<>());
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
                var in=mail.incoming(own.seal);
                var out=mail.outgoing(own.seal);
                if (!own.note.isBlank()) text.append("\n"+own.note);
                if (own.lastSale!=null) text.append("\nПоследний чек · "+own.lastSale.receipt()
                        +" · "+own.lastSale.menu().price()+" + "+MailFunds.FEE+" spur");
                if (in!=null) {
                    text.append("\nВходящее · "+in.label());
                    if (in.ticket!=null) {
                        text.append(" · резерв "+in.total()+" spur");
                        if (in.phase==Phase.WAIT) text.append(button(actor,box,"Снять доставку, оставить самовывоз","cancel",in.id,null));
                    } else text.append(" · от "+mail.boxes.get(in.from).name);
                }
                if (!own.inbox.isEmpty()) text.append("\n").append(own.inbox.getHoverName()).append(" × "+own.inbox.getCount())
                        .append(button(actor,box,"Получить","receive",own.received,own.inbox));
                if (!own.refund.isEmpty()) text.append(button(actor,box,"Вернуть монеты","refund",own.refundTicket.receipt(),null));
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
                            if (!dest.town.equals(own.town) || dest==own || !dest.free() || mail.incoming(dest.seal)!=null
                                    || dest.pos.getY()!=own.pos.getY()) continue;
                            text.append(button(actor,box,dest.name,"send",dest.seal,item));
                            count++;
                        }
                        if (count==0) text.append(" · нет свободных адресов на этой высоте");
                    }
                }
                text.append(button(actor,box,"Обновить","view",null,null));
                if (in==null && out==null && own.free() && own.returned.isEmpty())
                    text.append(button(actor,box,"Отключить","remove",null,null));
            }
            actor.displayClientMessage(text,false);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            actor.displayClientMessage(Component.literal("Почта · "+failure.getMessage()),false);
        }
    }

    private static void act(ServerPlayer actor,UUID nonce) {
        var l=actor.serverLevel();
        var o=pages.getOrDefault(actor,List.of()).stream().filter(x->x.nonce.equals(nonce)).findFirst().orElseThrow(()->new IllegalArgumentException(OLD));
        pages.remove(actor);
        require(o.world.equals(l.dimension().location().toString()) && l.getGameTime()<o.until,OLD);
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
            mail.register(new Address(o.seal,actor.getUUID(),id,o.pos,actor.getGameProfile().getName()));
        } else {
            require(own!=null && own.owner.equals(actor.getUUID()) && o.pos.equals(own.pos),OLD);
            switch (o.action) {
                case "send" -> {
                    var item=actor.getMainHandItem();
                    var dest=mail.boxes.get(o.target);
                    mail.checkDestination(dest,own.pos);
                    require(own.intact(l) && dest.intact(l) && own.town.equals(dest.town) && sendable(item)
                            && o.item.equals(item.save(l.registryAccess())),OLD);
                    var t=new Trip(UUID.randomUUID(),own.seal,dest.seal,null,List.of(),item.copy());
                    mail.add(t);
                    actor.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                    actor.containerMenu.broadcastChanges();
                    own.note="Отправление принято · "+t.id;
                }
                case "cancel" -> {
                    var t=mail.trips.get(o.target);
                    require(t!=null && (own.seal.equals(t.from) || t.ticket!=null && own.seal.equals(t.to) && t.phase==Phase.WAIT),OLD);
                    mail.cancel(t);
                }
                case "receive","return","refund" -> {
                    boolean refund=o.action.equals("refund"),back=o.action.equals("return");
                    var item=back?own.returned:own.inbox;
                    require(refund?!own.refund.isEmpty() && own.refundTicket.receipt().equals(o.target):!item.isEmpty() && o.item.equals(item.save(l.registryAccess()))
                            && (back || Objects.equals(o.target,own.received)),OLD);
                    var add=MailFunds.insert(actor.getInventory(),36,refund?own.refund:List.of(item),mail.lookup);
                    add.apply();
                    if (refund) { own.refund=List.of(); own.refundTicket=null; }
                    else if (back) own.returned=ItemStack.EMPTY;
                    else own.inbox=ItemStack.EMPTY;
                    own.note=refund?"Резерв возвращён":"Получено";
                    mail.changed();
                    actor.containerMenu.broadcastChanges();
                }
                case "remove" -> mail.remove(own);
                case "view" -> {}
                default -> throw new IllegalArgumentException(OLD);
            }
        }
        open(actor,o.pos);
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
