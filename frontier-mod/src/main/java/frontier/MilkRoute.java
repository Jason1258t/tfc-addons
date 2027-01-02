package frontier;

import frontier.CheeseJob.Staff;
import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** One signed draw and its destination. The source and receiver are never interchangeable. */
record MilkRoute(Staff staff, BlockPos source, DairyDestination from, int stock,
                 BlockPos receiver, DairyDestination to, int initial, int amount, MilkCart.Plan team) {
    static final int SLOT=4;
    static final String CHANGE="Условия рейса изменились. Проверьте запас, тару и рабочие точки";
    record Access(Context context, Entity npc, ChestBlockEntity chest, BlockEntity tap, BlockEntity end) {}

    MilkRoute {
        require(!staff.worker().equals(LandBook.NONE) && !staff.town().equals(LandBook.NONE)
                && !staff.owner().equals(LandBook.NONE) && !staff.vacancy().equals(LandBook.NONE)
                && !staff.work().equals(staff.core()) && staff.work().closerThan(staff.core(),64), CHANGE);
        for (var pos:new BlockPos[]{source,receiver})
            require(!pos.equals(staff.work()) && !pos.equals(staff.core()) && pos.closerThan(staff.core(),64),CHANGE);
        require(!source.equals(receiver) && !from.tap().equals(to.tap()) && !from.equals(DairyDestination.BARREL)
                && LandBook.milkChoice(amount,team!=null)>=0 && stock>=amount && stock<=from.capacity()
                && stock%1000==0 && initial>=0 && initial%1000==0 && initial<=to.capacity()-amount
                && (amount<10000)==to.equals(DairyDestination.BARREL) && (amount>=10000 || initial==0),CHANGE);
        from.verify(source);
        to.verify(receiver);
        if (team!=null) require(team.owner().equals(staff.owner()) && team.tap().equals(source)
                && team.work().equals(receiver) && team.count()==Math.max(1,amount/10000),CHANGE);
    }

    int count() {return Math.max(1,amount/10000);}
    int portion() {return amount/count();}
    int choice() {return LandBook.milkChoice(amount,team!=null);}
    boolean uses(BlockPos pos) {return source.equals(pos) || receiver.equals(pos) || staff.work().equals(pos);}

    static Staff staff(Context c,UUID worker) {
        var person=c.town().resident(worker);
        require(person!=null && c.town().vacancy(person.vacancy())!=null,"Выберите нанятого сыровара");
        return new Staff(c.town().id(),c.town().owner(),c.core().getBlockPos(),worker,person.vacancy(),
                BlockPos.of(c.town().vacancy(person.vacancy()).work()));
    }

    static int milk(BlockEntity be) {
        var fluid=DairyTfc.tank(be).getFluidInTank(0);
        return fluid.isEmpty()?0:DairyTfc.Milk.contents(fluid)==DairyTfc.Milk.COW.ordinal()?fluid.getAmount():-1;
    }

    static boolean free(ServerLevel l,BlockPos pos) {
        return !DairyJob.occupied(l,pos) && !CheeseJob.occupied(l,pos);
    }

    static MilkRoute quote(Context c,UUID worker,BlockPos source,BlockPos receiver,int choice) {
        var l=c.level();
        var staff=staff(c,worker);
        require(!CellarJob.busy(l,worker) && !MilkRun.busy(l,worker) && !MilkRun.occupied(l,staff.work()) && CheeseJob.active(l,worker)==null,
                "Сначала завершите текущее поручение сыровара");
        require(!source.equals(receiver) && free(l,source) && free(l,receiver),"Эти ёмкости совпадают или уже заняты");
        int amount=switch(choice) {
            case 0,2 -> 2000;
            case 1,3 -> 4000;
            case 4,5 -> 10000;
            case 6 -> 20000;
            case 7 -> 30000;
            default -> throw new IllegalArgumentException(CHANGE);
        };
        var from=DairyDestination.at(c,source);
        var to=DairyDestination.at(c,receiver);
        require(from!=null && !from.equals(DairyDestination.BARREL) && to!=null,"Проверьте доступ к крану и приёмнику");
        int stock=milk(l.getBlockEntity(source)), initial=milk(l.getBlockEntity(receiver));
        require(stock>=amount,"Не хватает коровьего молока в накопителе");
        require(initial>=0 && initial<=to.capacity()-amount,"В приёмнике не хватает места или другое молоко");
        MilkCart.Plan team=null;
        if (choice==2 || choice==3 || choice>=5) {
            var parking=MilkRun.get(l).stands.get(source);
            int count=Math.max(1,amount/10000);
            team=parking==null?MilkCart.quote(c,source,receiver,count):parking.inspect(c,from,receiver,count);
        }
        var route=new MilkRoute(staff,source,from,stock,receiver,to,initial,amount,team);
        require(route.choice()==choice,CHANGE);
        return route;
    }

    private static void permissions(Context c,Entity npc,BlockEntity be) {
        var positions=be instanceof MilkVat vat?vat.sections().toArray(BlockPos[]::new):new BlockPos[]{be.getBlockPos()};
        require(positions.length>0 && DairyAccess.permissions(c.level(),c.actor(),npc,null,positions),
                "Сыровару нужен доступ ко всей ёмкости");
    }

    Access access(Context c,boolean picked,boolean drawn,boolean delivered,boolean reuse) {
        var l=c.level();
        var npc=CheeseJob.employee(c,staff);
        require(!CellarJob.busy(l,staff.worker()) && !CheeseJob.get(l).quarantined() && CheeseJob.active(l,staff.worker())==null
                && !DairyJob.occupied(l,source) && !DairyJob.occupied(l,receiver)
                && !DairyPens.get(l).quarantined() && DairyPens.get(l).receiver(receiver)==null,
                "Завершите дойку или освободите приёмник у сыроварни");
        var chest=DairyAccess.station(c,staff.work());
        require(DairyAccess.permissions(l,c.actor(),npc,null,staff.work()),"Нет доступа к рабочему сундуку");
        if (!reuse && (team==null || !picked)) for (int i=0;i<count();i++) {
            var slot=chest.getItem(SLOT+i);
            require(picked?slot.isEmpty():MilkCarrier.empty(slot),picked?"Освободите ячейки тары для возврата":
                    "Положите по одной пустой дубовой бочке TFC в ячейки с пятой, всего "+count());
        }
        if (delivered) return new Access(c,npc,chest,null,null);
        require(from.equals(DairyDestination.at(c,source)) && to.equals(DairyDestination.at(c,receiver)),CHANGE);
        var tap=l.getBlockEntity(source);
        var end=l.getBlockEntity(receiver);
        permissions(c,npc,tap);
        permissions(c,npc,end);
        require(milk(tap)==stock-(drawn?amount:0) && milk(end)==initial,
                "Объём молока изменился. Сверьте обе ёмкости");
        require(to.equals(DairyDestination.BARREL)?MilkCarrier.accepts(l,receiver,amount)
                :MilkCarrier.room(l,receiver,staff.owner(),to),"Нужна свободная ёмкость под заказанную партию");
        return new Access(c,npc,chest,tap,end);
    }

    CompoundTag save() {
        var t=new CompoundTag();
        t.putUUID("Town",staff.town());
        t.putUUID("Owner",staff.owner());
        t.putUUID("Worker",staff.worker());
        t.putUUID("Vacancy",staff.vacancy());
        t.putLong("Core",staff.core().asLong());
        t.putLong("Work",staff.work().asLong());
        t.putLong("Source",source.asLong());
        t.putLong("Receiver",receiver.asLong());
        var a=new CompoundTag();
        var b=new CompoundTag();
        from.write(a);
        to.write(b);
        t.put("From",a);
        t.put("To",b);
        t.putInt("Stock",stock);
        t.putInt("Initial",initial);
        t.putInt("Amount",amount);
        t.putInt("Choice",choice());
        if (team!=null) {
            t.putUUID("Horse",team.horse());
            t.putUUID("Cart",team.cart());
            t.putString("Side",team.side().name());
        }
        return t;
    }

    static MilkRoute read(CompoundTag t) {
        require(t.hasUUID("Town") && t.hasUUID("Owner") && t.hasUUID("Worker") && t.hasUUID("Vacancy")
                && (!t.contains("Cart") || t.hasUUID("Cart") && t.hasUUID("Horse")),CHANGE);
        var s=new Staff(t.getUUID("Town"),t.getUUID("Owner"),BlockPos.of(t.getLong("Core")),
                t.getUUID("Worker"),t.getUUID("Vacancy"),BlockPos.of(t.getLong("Work")));
        var src=BlockPos.of(t.getLong("Source"));
        var dst=BlockPos.of(t.getLong("Receiver"));
        int n=t.getInt("Amount");
        var team=t.contains("Cart")?new MilkCart.Plan(s.owner(),src,dst,t.getUUID("Horse"),t.getUUID("Cart"),
                net.minecraft.core.Direction.valueOf(t.getString("Side")),Math.max(1,n/10000)):null;
        var route=new MilkRoute(s,src,DairyDestination.load(t.getCompound("From")),t.getInt("Stock"),
                dst,DairyDestination.load(t.getCompound("To")),t.getInt("Initial"),n,team);
        require(route.save().equals(t),CHANGE);
        return route;
    }
}
