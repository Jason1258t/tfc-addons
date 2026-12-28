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

    private static Component click(String name,String cmd) {
        return Component.literal(" ["+name+"]").withStyle(s->s.withColor(ChatFormatting.DARK_GREEN)
                .withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,cmd)));
    }

    static Component actions(ServerPlayer owner,Supper.View view) {
        var order=view.order();
        var out=Component.empty();
        if (view.phase().equals("CANCELLED")) return out;
        if (view.phase().equals("PICKUP")) out.append(click("Отменить","/frontier-supper cancel "+order));
        if (!view.phase().equals("DONE"))
            return out.append(click("Проверить заказ","/frontier-supper status "+order));
        int mask=KitchenJob.issued(owner.serverLevel(),order);
        int spoiled=KitchenJob.discarded(owner.serverLevel(),order);
        var receipts=owner.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        for (int i=0;i<2;i++) {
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
        var marker=chest.getPersistentData().getCompound(PrivateEmployment.KEY);
        var roster=SettlementRoster.get(level);
        var town=marker.hasUUID("Town")?roster.town(marker.getUUID("Town")):null;
        require(town!=null && !roster.quarantined() && town.owner().equals(owner.getUUID())
                && PrivateEmployment.marker(town.id(),town.owner(),store.asLong()).equals(marker),
                "Нужен собственный кухонный сундук без другого договора");
        var core=BlockPos.of(town.core());
        var active=KitchenJob.activeOrder(owner,town.id(),store);
        var out=Component.literal("Овощной суп · две порции по "+Supper.EACH+" spur · оплата при получении");
        if (active!=null) return out.append(actions(owner,Supper.status(owner,active)));
        for (var b:KitchenJob.latest(level,owner.getUUID(),town.id(),core)) {
            if (!b.store().equals(store) || b.reservation()==null) continue;
            var view=Supper.status(owner,b.order());
            out.append(actions(owner,view));
            if (view.sold()+view.discarded()<2) return out;
        }
        String problem=null;
        for (var r:town.residents()) {
            var v=town.vacancy(r.vacancy());
            if (r.phase()!=SettlementRoster.Phase.HIRED || v==null || !v.role().equals("cook")) continue;
            var kitchen=KitchenReadiness.orders(owner,core,r.npc(),store);
            if (!kitchen.canPrepare() || !kitchen.route()) {
                if (kitchen.store()!=null || problem==null) problem=kitchen.reason();
                continue;
            }
            return out.append("\nКотелок · "+BlockPos.of(v.work()).toShortString()).append(
                    click("Заказать на двоих за "+Supper.TOTAL+" spur","/frontier-supper order "+coords(core)
                            +" "+UUID.randomUUID()+" "+r.npc()+" "+coords(store)+" "+Supper.TOTAL));
        }
        return out.append("\n"+(problem==null?"Наймите повара у котелка":problem));
    }
}
