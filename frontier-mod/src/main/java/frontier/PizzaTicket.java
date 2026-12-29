package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** The posted menu binds an explicit choice of counter, cook, two appliances and price. */
record PizzaTicket(UUID order,UUID buyer,UUID receipt,Menu menu) {
    static final String SIGN="FrontierPizzaMenu", ACTIVE="FrontierPizzaOrder";
    static final int PRICE=PizzaPrice.quote();

    record Menu(DiningRoom.Counter point,BlockPos core,BlockPos bowl,BlockPos top,int price) {
        Menu {
            core=core.immutable();
            bowl=bowl.immutable();
            top=top.immutable();
            var pot=point.pot();
            require(price>0 && price<=1024 && !bowl.equals(top.below()) && !bowl.equals(pot)
                    && !bowl.equals(point.store()) && !top.below().equals(pot) && !top.below().equals(point.store()),
                    "Проверьте цену и адреса кухни");
            for (var p:new BlockPos[]{bowl,top.below()})
                require(p.getY()==pot.getY() && p.getX()>>4==pot.getX()>>4 && p.getZ()>>4==pot.getZ()>>4
                        && p.distManhattan(pot)<=6,"Чаша и печь должны быть рядом с котелком");
            binding(point,core,point.seal());
        }

        KitchenAccess.Binding binding(UUID id) { return binding(point,core,id); }
        private static KitchenAccess.Binding binding(DiningRoom.Counter point,BlockPos core,UUID id) {
            return new KitchenAccess.Binding(id,point.town(),point.owner(),point.cook(),point.vacancy(),
                    core,point.pot(),point.store(),true);
        }

        CompoundTag write() {
            var n=new CompoundTag();
            n.put("Point",point.write());
            n.putLong("Core",core.asLong());
            n.putLong("Bowl",bowl.asLong());
            n.putLong("Top",top.asLong());
            n.putInt("Price",price);
            return n;
        }

        static Menu read(CompoundTag n) {
            var m=new Menu(DiningRoom.Counter.read(n.getCompound("Point")),BlockPos.of(SettlementData.number(n,"Core")),
                    BlockPos.of(SettlementData.number(n,"Bowl")),BlockPos.of(SettlementData.number(n,"Top")),n.getInt("Price"));
            require(n.equals(m.write()),"Сверьте меню пиццы");
            return m;
        }

        KitchenAccess check(ServerLevel l,UUID order,boolean preview) {
            var owner=l.players().stream().filter(player->point.owner().equals(player.getUUID())).findFirst().orElse(null);
            require(point.equals(DiningRoom.registered(l,point.store()))
                    && DiningRoom.open(l,point.town(),point.cook(),point.store()),"Откройте прежний прилавок");
            var a=KitchenAccess.check(l,binding(order),owner,preview);
            require(a!=null,"Проверьте присутствие владельца, повара, права и рабочую смену");
            for (var p:new BlockPos[]{bowl,top.below()}) TerritoryGuard.site(owner,point.town(),p,false);
            require(type(l,bowl).equals("firmalife:mixing_bowl") && type(l,top).endsWith("_oven_top")
                    && type(l,top.below()).endsWith("_oven_bottom"),"Верните чашу и печь на прежние места");
            return a;
        }

        boolean route(ServerLevel l) {
            for (var p:new BlockPos[]{point.store(),point.pot(),bowl,top.below()})
                if (ResidentRoutines.adjacent(l,p)==null) return false;
            return true;
        }
    }

    private static String type(ServerLevel l,BlockPos p) {
        var id=BuiltInRegistries.BLOCK.getKey(l.getBlockState(p).getBlock());
        return id.getNamespace().equals("firmalife")?id.toString():"";
    }

    static Menu discover(ServerPlayer actor,DiningRoom.Counter point) {
        var l=actor.serverLevel();
        var pot=point.pot();
        require(point.owner().equals(actor.getUUID()) && l.hasChunkAt(pot),"Настройка доступна владельцу");
        BlockPos bowl=null,top=null;
        for (var p:BlockPos.betweenClosed(pot.offset(-6,0,-6),pot.offset(6,0,6))) {
            if (p.distManhattan(pot)>6 || p.getX()>>4!=pot.getX()>>4 || p.getZ()>>4!=pot.getZ()>>4) continue;
            var id=type(l,p);
            if (id.equals("firmalife:mixing_bowl")) {
                require(bowl==null,"Оставьте одну чашу у котелка");
                bowl=p.immutable();
            } else if (id.endsWith("_oven_bottom")) {
                require(top==null,"Оставьте одну печь у котелка");
                top=p.above().immutable();
            }
        }
        require(top!=null && bowl!=null,"Нужны чаша и печь в том же чанке в пределах шести шагов от котелка");
        var town=SettlementRoster.get(l).town(point.town());
        require(town!=null,"Проверьте поселение");
        return new Menu(point,BlockPos.of(town.core()),bowl,top,PRICE);
    }

    static ChestBlockEntity nearby(ServerPlayer actor,DiningRoom.Counter point) {
        var l=actor.serverLevel();
        var p=point.store();
        require(actor.isAlive() && !actor.isSpectator() && actor.mayBuild() && l.hasChunkAt(p)
                && actor.distanceToSqr(Vec3.atCenterOf(p))<=36 && l.mayInteract(actor,p)
                && CourierAccess.permitted(l,actor,new BlockPos[]{p}) && point.equals(DiningRoom.registered(l,p))
                && l.getBlockEntity(p) instanceof ChestBlockEntity chest && chest.canOpen(actor)
                && point.write().equals(chest.getPersistentData().get(DiningRoom.KEY)),"Подойдите к прежнему прилавку");
        return (ChestBlockEntity)l.getBlockEntity(p);
    }

    PizzaTicket {
        require(!order.equals(receipt) && !order.equals(menu.point.seal()),"Сверьте номер чека");
    }

    CompoundTag write() {
        var n=new CompoundTag();
        n.putUUID("Order",order);
        n.putUUID("Buyer",buyer);
        n.putUUID("Receipt",receipt);
        n.put("Menu",menu.write());
        return n;
    }

    static PizzaTicket read(CompoundTag n) {
        require(n.hasUUID("Order") && n.hasUUID("Buyer") && n.hasUUID("Receipt") && n.contains("Menu",10),
                "В заказе отсутствует номер, покупатель, чек или меню");
        var t=new PizzaTicket(n.getUUID("Order"),n.getUUID("Buyer"),n.getUUID("Receipt"),Menu.read(n.getCompound("Menu")));
        require(n.equals(t.write()),"Сверьте заказ пиццы");
        return t;
    }
}
