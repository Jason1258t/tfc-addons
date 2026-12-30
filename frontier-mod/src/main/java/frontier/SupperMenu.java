package frontier;

import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** All buttons run ordinary commands. A menu message never reserves stock or a cook. */
final class SupperMenu {
    private SupperMenu() {}

    static Component click(String name,String cmd) {
        return click(Component.literal(name),cmd);
    }

    static Component click(Component name,String cmd) {
        return Component.literal(" [").append(name).append("]").withStyle(s->s.withColor(ChatFormatting.DARK_GREEN)
                .withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,cmd)));
    }

    static int size(Supper.View view) {return view.second()==null?1:2;}

    static Component worker(ServerPlayer owner,UUID employee,UUID order) {
        var phase=KeeperLunch.privateOrder(owner,order)
                ? KeeperLunch.reservedStatus(owner,employee,order).phase()
                : MunicipalLunch.status(owner,employee,order).phase();
        String message=switch(phase) {
            case "PICKUP" -> "повар собирает продукты";
            case "LOAD","IGNITE","COOK" -> "повар готовит обед";
            case "RETURN" -> "повар несёт миску";
            case "WAITING" -> "порция ждёт обеденного перерыва";
            case "WALKING" -> "работник идёт за обедом";
            case "PAYING" -> "идёт оплата";
            case "PAID" -> "обед оплачен";
            case "EATING" -> "работник ест";
            case "EATEN" -> "работник возвращает миску";
            case "SPOILED" -> "сдана испорченная порция";
            case "DONE" -> "обед завершён";
            case "CANCELLED" -> "заказ отменён";
            default -> "проверьте заказ и кассу";
        };
        var pause=KitchenJob.pause(owner,order);
        if (!pause.isBlank()) message=pause;
        var text=Component.literal("Работник "+employee.toString().substring(0,8)+" · "+message);
        if (!phase.equals("DONE") && !phase.equals("CANCELLED"))
            text.append(click("Проверить","/frontier-supper track "+order+" "+employee));
        if (Supper.discardable(owner,order,1))
            text.append(click("Списать без оплаты",
                    "/frontier-supper withdraw "+order+" "+employee));
        return text;
    }

    private static Component pot(ServerPlayer owner,UUID order) {
        var source=Supper.source(owner,order);
        if (source==null) return Component.empty();
        return switch (Supper.remainder(owner,source)) {
            case "FRESH" -> Component.literal("\nВ котелке ещё одна порция. Срок свежести прежний.");
            case "CLAIMED" -> Component.literal("\nОстаток в котелке уже заказан.");
            case "ROTTEN" -> {
                var text=Component.literal("\nСуп в котелке испортился.");
                if (Supper.canDiscardRemainder(owner,source))
                    text.append(click("Списать без оплаты","/frontier-supper discard-pot "+source+" confirm"));
                else text.append(" Подойдите к котелку и прилавку. Понадобится пустая миска.");
                yield text;
            }
            case "HELD" -> Component.literal("\nПроверьте котелок и остаток супа.");
            default -> Component.empty();
        };
    }

    static Component actions(ServerPlayer owner,Supper.View view) {
        var order=view.order();
        var out=Component.empty();
        if (view.phase().equals("CANCELLED")) return out;
        if (size(view)==1) {
            out.append(pot(owner,order));
            var reservation=KitchenJob.ordered(owner,order).reservation();
            if (reservation.worker()) {
                var buyer=reservation.first().buyer();
                boolean pending=reservation.keeper() ? KeeperLunch.pending(owner.serverLevel(),buyer)
                        : MunicipalLunch.pending(owner.serverLevel(),buyer);
                if (view.sold()+view.discarded()==0 || pending)
                    return out.append("\n").append(worker(owner,buyer,order));
                return out;
            }
        }
        var pause=KitchenJob.pause(owner,order);
        if (!pause.isBlank()) out.append("\n"+pause);
        if (view.phase().equals("PICKUP")) out.append(click("Отменить","/frontier-supper cancel "+order));
        if (!view.phase().equals("DONE"))
            return out.append(click("Проверить заказ","/frontier-supper status "+order));
        int mask=KitchenJob.issued(owner.serverLevel(),order);
        int spoiled=KitchenJob.discarded(owner.serverLevel(),order);
        var receipts=owner.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        for (int i=0;i<size(view);i++) {
            var id=i==0?view.first():view.second();
            if ((spoiled & (1<<i))!=0) continue;
            if ((mask & (1<<i))==0) {
                if (Supper.discardable(owner,order,i+1))
                    out.append(click("Списать испорченную №"+(i+1)+" без оплаты",
                            "/frontier-supper discard "+order+" "+(i+1)+" confirm"));
                else out.append(click("Забрать №"+(i+1)+" за "+Supper.EACH+" spur",
                        "/frontier-supper collect "+order+" "+(i+1)+" "+Supper.EACH));
            }
            else if (receipts.getCompound(RestaurantCounter.key(id)).getBoolean("Eaten"))
                out.append(click("Вернуть миску №"+(i+1),"/frontier-restaurant return "+order+" "+id));
        }
        return out;
    }

    static Component look(ServerPlayer owner) {
        var hit=owner.pick(Math.min(6,owner.blockInteractionRange()),1,false);
        if (!(hit instanceof BlockHitResult block) || hit.getType()!=HitResult.Type.BLOCK)
            throw new IllegalArgumentException("Посмотрите на свой именной сундук кухни");
        return at(owner,block.getBlockPos());
    }

    private static String coords(BlockPos p) {return p.getX()+" "+p.getY()+" "+p.getZ();}

    static Component at(ServerPlayer owner,BlockPos store) {
        var level=owner.serverLevel();
        require(owner.isAlive() && owner.mayBuild() && !owner.isSpectator()
                && owner.distanceToSqr(Vec3.atCenterOf(store))<=36 && level.hasChunkAt(store)
                && level.mayInteract(owner,store) && CourierAccess.permitted(level,owner,new BlockPos[]{store}),
                "Подойдите к своему прилавку");
        if (!(level.getBlockEntity(store) instanceof ChestBlockEntity chest))
            throw new IllegalArgumentException("Выберите именной сундук");
        if (PizzaMenu.visible(owner,store) && !DiningRoom.registered(level,store).owner().equals(owner.getUUID()))
            return PizzaMenu.page(owner,store);
        var marker=chest.getPersistentData().getCompound(PrivateEmployment.KEY);
        var roster=SettlementRoster.get(level);
        var town=marker.hasUUID("Town")?roster.town(marker.getUUID("Town")):null;
        require(town!=null && !roster.quarantined() && town.owner().equals(owner.getUUID())
                && PrivateEmployment.marker(town.id(),town.owner(),store.asLong()).equals(marker),
                "Нужен собственный кухонный сундук без другого договора");
        var core=BlockPos.of(town.core());
        var active=KitchenJob.activeOrder(owner,town.id(),store);
        var out=Component.literal("Овощной суп · "+Supper.EACH+" spur за порцию при получении");
        int remaining=KitchenJob.remainingOrders(level);
        if (remaining<100) out.append(remaining==0?"\nЖурнал кухни заполнен. Новые заказы недоступны."
                :"\nВ журнале осталось мест для заказов · "+remaining);
        var registered=DiningRoom.registered(level,store);
        for (var claim:MealClaims.town(owner,town.id()))
            if (claim.store().equals(store)) out.append("\n"+MealRefund.describe(level,claim));
        if (registered!=null && registered.town().equals(town.id())) {
            var pizza=PizzaMenu.page(owner,store);
            if (!pizza.getString().isBlank()) out.append("\n").append(pizza);
            if (PizzaOrders.get(level).at(store)!=null) return out;
            boolean open=DiningRoom.open(level,town.id(),registered.cook(),store);
            out.append(open?"\nЗаказы жителей принимаются":"\nПроверьте назначение повара");
            out.append(click("Закрыть для жителей","/frontier-supper close "+town.id()+" "
                    +registered.cook()+" "+coords(store)+" "+DiningRoom.revision(level)));
            for (var employee:town.residents()) {
                var job=town.vacancy(employee.vacancy());
                if (employee.phase()!=SettlementRoster.Phase.HIRED || job==null
                        || !LunchChoice.eligible(job.role(),job.workBlock())) continue;
                String role=SettlementRoles.get().labels().get(job.role());
                out.append("\n"+role+" · "+BlockPos.of(job.work()).toShortString()+" · ");
                try {
                    out.append(ResidentDining.report(owner,employee.npc()));
                } catch (IllegalArgumentException|IllegalStateException unavailable) {
                    out.append("проверьте договор и ведомость");
                }
            }
            for (var a:town.privateAccounts.values()) {
                if (!a.employer().equals(owner.getUUID()) || (!a.available() && !a.lunches().pending())) continue;
                out.append("\n"+a.title()+" · "+BlockPos.of(a.person().work()).toShortString()+" · "
                        +ResidentDining.report(level,a.npc(),a.lunches(),a.balance()));
            }
        }
        for (var bill:Restaurant.previousBowls(owner,store)) {
            out.append("\nЗаказ …"+bill.meal().toString().substring(28));
            out.append(click("Вернуть миску №"+bill.portion(),
                    "/frontier-restaurant return "+bill.meal()+" "+bill.receipt()));
        }
        if (active!=null) return out.append(actions(owner,Supper.status(owner,active)));
        UUID shown=null;
        for (var b:KitchenJob.latest(level,owner.getUUID(),town.id(),core)) {
            if (!b.store().equals(store) || b.reservation()==null) continue;
            var view=Supper.status(owner,b.order());
            out.append(actions(owner,view));
            if (view.sold()+view.discarded()<size(view)) return out;
            if (size(view)==1) shown=Supper.source(owner,b.order());
        }
        String problem=null;
        for (var r:town.residents()) {
            var v=town.vacancy(r.vacancy());
            if (r.phase()!=SettlementRoster.Phase.HIRED || v==null || !v.role().equals("cook")) continue;
            if (registered!=null && !registered.cook().equals(r.npc())) continue;
            var source=Supper.reserveAt(owner,core,r.npc(),store);
            if (source!=null && !source.equals(shown)) out.append(pot(owner,source));
            var kitchen=KitchenReadiness.orders(owner,core,r.npc(),store);
            if (!kitchen.canPrepare() || !kitchen.route()) {
                // A pizzeria can open without first stocking soup ingredients or ceramic bowls.
                if (registered==null && kitchen.store()!=null && kitchen.store().equals(store))
                    out.append("\nКотелок · "+BlockPos.of(v.work()).toShortString())
                            .append(click("Открыть для жителей","/frontier-supper open "+town.id()+" "
                                    +r.npc()+" "+coords(store)+" "+DiningRoom.revision(level)));
                if (kitchen.store()!=null || problem==null) problem=kitchen.reason();
                continue;
            }
            out.append("\nКотелок · "+BlockPos.of(v.work()).toShortString());
            if (registered==null)
                out.append(click("Открыть для жителей","/frontier-supper open "+town.id()+" "
                        +r.npc()+" "+coords(store)+" "+DiningRoom.revision(level)));
            String args=coords(core)+" "+UUID.randomUUID()+" "+r.npc()+" "+coords(store)+" ";
            out.append(click("Заказать одну за "+Supper.EACH+" spur","/frontier-supper single "+args+Supper.EACH));
            var pair=KitchenReadiness.orders(owner,core,r.npc(),store,2);
            if (pair.canPrepare() && pair.route())
                out.append(click("На двоих за "+Supper.TOTAL+" spur","/frontier-supper order "+args+Supper.TOTAL));
            else if (source==null) out.append("\nНа двоих · "+pair.reason());
            return out;
        }
        return out.append("\n"+(problem==null?"Наймите повара у котелка":problem));
    }
}
