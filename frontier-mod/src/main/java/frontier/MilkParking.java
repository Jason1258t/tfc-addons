package frontier;

import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

import static frontier.MilkRoute.CHANGE;
import static frontier.Territory.require;

/** The farm keeps the harness between orders. Only the entity owns the portable barrels. */
record MilkParking(UUID town,BlockPos core,DairyDestination source,MilkCart cart) {
    MilkParking {
        var plan=cart.plan();
        require(cart.home() && !town.equals(LandBook.NONE) && !source.equals(DairyDestination.BARREL)
                && plan.tap().closerThan(core,64) && plan.work().closerThan(core,64),CHANGE);
        source.verify(plan.tap());
    }

    BlockPos tap() {return cart.plan().tap();}
    boolean owned(Context c) {
        return c.town().id().equals(town) && c.core().getBlockPos().equals(core)
                && cart.plan().owner().equals(c.actor().getUUID());
    }

    MilkCart.Plan inspect(Context c,DairyDestination from,BlockPos receiver,int count) {
        var plan=cart.plan();
        require(owned(c) && source.equals(from),"Проверьте назначение крана на стоянке");
        require(plan.work().equals(receiver) && plan.count()==count,
                "На стоянке "+plan.count()+" боч. для "+plan.work().toShortString()+". Сменить состав можно у повозки");
        require(cart.available(c),"Проверьте упряжку, бочки и дорогу от крана");
        return plan;
    }

    CompoundTag save() {
        var t=new CompoundTag();
        t.putUUID("Town",town);
        t.putLong("Core",core.asLong());
        var from=new CompoundTag();
        source.write(from);
        t.put("From",from);
        t.put("Cart",cart.save());
        return t;
    }

    static MilkParking read(CompoundTag t) {
        var p=new MilkParking(t.getUUID("Town"),BlockPos.of(SettlementData.number(t,"Core")),
                DairyDestination.load(t.getCompound("From")),MilkCart.read(t.getCompound("Cart")));
        require(p.save().equals(t),CHANGE);
        return p;
    }
}
