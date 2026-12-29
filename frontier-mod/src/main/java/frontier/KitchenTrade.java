package frontier;

import frontier.FarmMarket.Action;
import frontier.FarmMarket.Request;
import frontier.FarmMarket.Result;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** One signed order, one physical purse. The order journal owns the purse and fences each handover. */
final class KitchenTrade {
    private KitchenTrade() {}
    private static final String INVALID="Сверьте заказ кухни и накладную фермера";
    private static final String UNAVAILABLE="Проверьте прилавок, остаток и свежесть партии фермера";
    private static final int SIZE=36;

    record Quote(UUID farmer,BlockPos work,UUID lot,String item,long date,int count,long unitSpur) {
        Quote {
            work=work.immutable();
            require(!farmer.equals(LandBook.NONE) && !lot.equals(LandBook.NONE) && date>=0
                    && (item.equals("tfc:food/cabbage") || item.equals("tfc:food/carrot"))
                    && count>=1 && count<=FreeFarmCounter.TERMS.limit()
                    && unitSpur==FreeFarmCounter.TERMS.unitSpur(),INVALID);
        }
        long total() { return Math.multiplyExact(count,unitSpur); }
        CompoundTag save() {
            var t=new CompoundTag();
            t.putUUID("Farmer",farmer);
            t.putLong("Work",work.asLong());
            t.putUUID("Lot",lot);
            t.putString("Item",item);
            t.putLong("Date",date);
            t.putInt("Count",count);
            t.putLong("Unit",unitSpur);
            return t;
        }
        static Quote read(CompoundTag t) {
            require(t.hasUUID("Farmer") && t.hasUUID("Lot"),INVALID);
            var q=new Quote(t.getUUID("Farmer"),BlockPos.of(t.getLong("Work")),t.getUUID("Lot"),
                    t.getString("Item"),t.getLong("Date"),t.getInt("Count"),t.getLong("Unit"));
            require(q.save().equals(t),INVALID);
            return q;
        }
    }

    private static void open(ServerLevel level,DiningRoom.Counter point) {
        require(point.equals(DiningRoom.registered(level,point.store()))
                && DiningRoom.open(level,point.town(),point.cook(),point.store()),"Проверьте именной прилавок кухни");
    }

    private static List<Quote> inspect(ServerLevel level,DiningRoom.Counter point,FarmAccess.Site site,boolean reserved) {
        open(level,point);
        require(site!=null && site.town().equals(point.town()) && !point.store().equals(site.work()),UNAVAILABLE);
        var farmer=site.farmer().getUUID();
        return active(farmer,site,FarmMarket.views(level,farmer),reserved,level.registryAccess());
    }

    static List<Quote> active(UUID farmer,FarmAccess.Site site,List<FarmMarket.View> lots,boolean reserved,
                              HolderLookup.Provider lookup) {
        var terms=site.terms();
        if (terms==null) return List.of();
        var seen=new HashSet<UUID>();
        var offers=new ArrayList<Quote>();
        for (var v:lots) {
            require(v.lot()!=null && seen.add(v.lot()),INVALID);
            int count=reserved?Math.min(v.reserved(),terms.limit()):v.available(terms);
            if (count<=0 || v.period()!=site.period() || v.rateBps()!=site.rateBps() || v.taxDue()!=0
                    || !KitchenTfc.is(v.stock(),"tfc:food/carrot") && !KitchenTfc.is(v.stock(),"tfc:food/cabbage")
                    || !FreeFarmCounter.product(v.stock())) continue;
            var image=v.stock().save(lookup);
            offers.add(new Quote(farmer,site.work(),v.lot(),BuiltInRegistries.ITEM.getKey(v.stock().getItem()).toString(),
                    CourierFood.date(image),count,terms.unitSpur()));
        }
        return List.copyOf(offers);
    }

    static List<Quote> quotes(ServerLevel level,DiningRoom.Counter point,UUID farmer) {
        return inspect(level,point,FreeFarmCounter.posted(level,null,farmer),false);
    }

    static Quote choose(List<Quote> offers,UUID lot,int count) {
        for (var q:offers) if (q.lot().equals(lot)) {
            require(count>0 && count<=q.count(),UNAVAILABLE);
            return new Quote(q.farmer(),q.work(),lot,q.item(),q.date(),count,q.unitSpur());
        }
        throw new IllegalArgumentException(UNAVAILABLE);
    }

    static Quote quote(ServerLevel level,DiningRoom.Counter point,UUID farmer,UUID lot,int count) {
        return choose(quotes(level,point,farmer),lot,count);
    }

    // Legacy callers may omit the lot only when there is exactly one usable offer.
    static Quote quote(ServerLevel level,DiningRoom.Counter point,UUID farmer,int count) {
        return single(quotes(level,point,farmer),count);
    }

    static Quote single(List<Quote> offers,int count) {
        require(offers.size()==1,"Выберите одну доступную партию у фермера");
        return choose(offers,offers.getFirst().lot(),count);
    }

    static int spur(ItemStack item) {
        int d=Restaurant.denomination(item);
        return d>=0 && PayrollPlan.VALUES[d]==1 ? d : -1;
    }

    // Use the ordinary register's exact transfer planner, restricted to unmodified spur coins.
    private static FarmInventory payment(ChestBlockEntity till,Quote q,FarmInventory destination) {
        var coins=FarmInventory.copy(till,till.getContainerSize(),KitchenTrade::spur);
        try {
            coins.pay(0,destination,0,q.total(),false);
        } catch (FarmMarket.Refusal unavailable) {
            throw new IllegalArgumentException("Для закупки положите в кассу кухни "+q.total()+" монет spur");
        }
        return coins;
    }

    static void funds(ChestBlockEntity till,Quote q) {
        payment(till,q,new FarmInventory(SIZE,KitchenTrade::spur));
    }

    static Wallet create(UUID order,DiningRoom.Counter point,Quote q) { return new Wallet(order,point,q); }

    private enum Phase { NEW, RESERVED, FUNDED, BOUGHT, RETURNING, CANCELLED, DELIVERED }

    static final class Wallet {
        private final UUID order;
        private final DiningRoom.Counter point;
        private final Quote q;
        private final SimpleContainer bag=new SimpleContainer(SIZE);
        private final CompoundTag data=new CompoundTag();
        private Phase phase=Phase.NEW;
        private boolean held;

        private Wallet(UUID order,DiningRoom.Counter point,Quote q) {
            require(!order.equals(LandBook.NONE) && !point.seal().equals(LandBook.NONE)
                    && !q.work().equals(point.store()) && !q.farmer().equals(point.cook())
                    && !q.lot().equals(order),INVALID);
            this.order=order;
            this.point=point;
            this.q=q;
        }
        UUID order() { return order; }
        DiningRoom.Counter point() { return point; }
        Quote quote() { return q; }
        boolean held() { return held; }
        boolean reserved() { return phase==Phase.RESERVED || phase==Phase.FUNDED; }
        boolean funded() { return phase==Phase.FUNDED || phase==Phase.RETURNING; }
        boolean bought() { return phase==Phase.BOUGHT || phase==Phase.DELIVERED; }
        boolean cancelled() { return phase==Phase.RETURNING || phase==Phase.CANCELLED; }
        boolean delivered() { return phase==Phase.DELIVERED || phase==Phase.CANCELLED; }

        private UUID id(String role) {
            return UUID.nameUUIDFromBytes(("frontier/kitchen/"+point.seal()+"/"+order+"/"+role).getBytes(StandardCharsets.UTF_8));
        }
        UUID actor() { return id("wallet"); }
        FarmStore.Port port() { return new FarmStore.Port(bag,data,bag::setChanged); }

        Request request(Action a) {
            return switch (a) {
                case RESERVE -> new Request(order,q.farmer(),a,q.lot(),q.count(),q.unitSpur(),-1);
                case CANCEL -> new Request(id("cancel"),q.farmer(),a,order,0,0,-1);
                case BUY -> new Request(id("buy"),q.farmer(),a,order,q.count(),q.unitSpur(),-1);
                default -> throw new IllegalArgumentException(INVALID);
            };
        }

        private boolean keeper(ServerLevel l,Mob carrier) {
            if (carrier==null || carrier.level()!=l || !carrier.isAlive() || !carrier.onGround()
                    || carrier.isPassenger() || carrier.isRemoved() || l.getEntity(carrier.getUUID())!=carrier
                    || !(carrier.distanceToSqr(Vec3.atCenterOf(q.work()))<=2.25)) return false;
            var town=SettlementRoster.get(l).town(point.town());
            var r=town==null?null:town.resident(carrier.getUUID());
            var job=r==null?null:town.vacancy(r.vacancy());
            var pay=SettlementPayroll.get(l);
            return job!=null && "warehouse_keeper".equals(job.role()) && r.phase()==SettlementRoster.Phase.HIRED
                    && r.missingSince()<0 && !pay.quarantined() && !pay.held(town.core())
                    && WarehouseVisit.paid(pay.account(carrier.getUUID()),town.core(),SettlementService.day(l));
        }

        boolean available(ServerLevel level) {
            if (!reserved() || held) return false;
            try { return q.equals(choose(inspect(level,point,FreeFarmCounter.posted(level,null,q.farmer()),true),q.lot(),q.count())); }
            catch (IllegalArgumentException unavailable) { return false; }
        }

        FarmAccess.Site authorize(ServerLevel l,Mob carrier,Request req) {
            var a=req.action();
            if (held || !req.equals(request(a))) return null;
            var site=FreeFarmCounter.posted(l,null,q.farmer());
            if (site==null || !site.town().equals(point.town()) || !site.work().equals(q.work())) return null;
            // Cancellation releases this purse's reservation even after spoilage or a rollover.
            if (a==Action.CANCEL) return reserved()?site:null;
            if (a==Action.RESERVE && phase!=Phase.NEW || a==Action.BUY && (phase!=Phase.FUNDED || !keeper(l,carrier))) return null;
            try { return q.equals(choose(inspect(l,point,site,a==Action.BUY),q.lot(),q.count())) ? site : null; }
            catch (IllegalArgumentException refused) { return null; }
        }

        private FarmMarket.Receipt receipt(ServerLevel level) {
            if (held || phase==Phase.NEW) throw new IllegalStateException(INVALID);
            var outcome=bought()?request(Action.BUY):cancelled()?request(Action.CANCEL):null;
            return FarmMarket.kitchenJournal(level,q.farmer()).checkKitchen(point.town(),q.work(),actor(),
                    port(),request(Action.RESERVE),outcome,phase==Phase.BOUGHT);
        }

        void check(ServerLevel level) {
            try {
                verify(level.registryAccess());
                receipt(level);
            } catch (RuntimeException mismatch) {
                throw new IllegalStateException(INVALID,mismatch);
            }
        }

        private Result exchange(ServerLevel level,Mob carrier,Action a,Phase next) {
            if (held) return new Result("HELD",null);
            try {
                verify(level.registryAccess());
                if (phase!=Phase.NEW) {
                    var existing=receipt(level);
                    if (existing.action()==a) return new Result("REPLAY",existing);
                }
                var result=FarmMarket.kitchen(level,this,carrier,request(a));
                if ("HELD".equals(result.status())) held=true;
                if ("OK".equals(result.status()) || "REPLAY".equals(result.status())) {
                    phase=next;
                    verify(level.registryAccess());
                    if (!receipt(level).equals(result.receipt())) throw new IllegalStateException(INVALID);
                }
                return result;
            } catch (RuntimeException disputed) {
                held=true;
                return new Result("HELD",null);
            }
        }

        Result reserve(ServerLevel l) { return exchange(l,null,Action.RESERVE,Phase.RESERVED); }
        Result cancel(ServerLevel l) { return exchange(l,null,Action.CANCEL,funded()?Phase.RETURNING:Phase.CANCELLED); }
        Result buy(ServerLevel l,Mob carrier) { return exchange(l,carrier,Action.BUY,Phase.BOUGHT); }

        private ServerLevel counter(ChestBlockEntity till) {
            if (!(till.getLevel() instanceof ServerLevel l) || !l.getServer().isSameThread() || till.isRemoved()
                    || !point.store().equals(till.getBlockPos()) || !l.hasChunkAt(point.store())
                    || l.getBlockEntity(point.store())!=till || till.getPersistentData().getCompound(RestaurantCounter.KEY).contains("Pending"))
                throw new IllegalStateException("Сверьте кассу и квитанции кухни");
            open(l,point);
            check(l);
            return l;
        }

        void withdraw(ChestBlockEntity till) {
            require(phase==Phase.RESERVED && !held,INVALID);
            var l=counter(till);
            require(available(l),UNAVAILABLE);
            var coins=new FarmInventory(SIZE,KitchenTrade::spur);
            var source=payment(till,q,coins);
            transfer(till,source,coins,Phase.FUNDED,l.registryAccess());
        }

        void deposit(ChestBlockEntity till) {
            require((phase==Phase.BOUGHT || phase==Phase.RETURNING) && !held,INVALID);
            var l=counter(till);
            var goods=FarmInventory.copy(bag,SIZE,KitchenTrade::spur);
            var dest=FarmInventory.copy(till,till.getContainerSize(),KitchenTrade::spur);
            try {
                if (phase==Phase.RETURNING) goods.pay(0,dest,0,q.total(),false);
                else {
                    int slot=0;
                    var cargo=goods.takeGoods(0,q.count());
                    while (slot<till.getContainerSize() && (!till.getItem(slot).isEmpty()
                            || !till.canPlaceItem(slot,cargo) || till.getMaxStackSize(cargo)<q.count())) slot++;
                    require(slot<till.getContainerSize(),"Освободите отдельную ячейку на кухне");
                    dest.put(cargo,slot,slot+1);
                }
            } catch (FarmMarket.Refusal full) {
                throw new IllegalArgumentException("Освободите место для возврата в кассу кухни");
            }
            transfer(till,dest,goods,bought()?Phase.DELIVERED:Phase.CANCELLED,l.registryAccess());
        }

        private void transfer(ChestBlockEntity till,FarmInventory counter,FarmInventory cargo,Phase next,HolderLookup.Provider lookup) {
            var drawer=counter.changes(till,lookup);
            var purse=cargo.changes(bag,lookup);
            held=true;
            try {
                if (next==Phase.FUNDED) counter.apply(till,drawer,lookup);
                cargo.apply(bag,purse,lookup);
                if (next!=Phase.FUNDED) counter.apply(till,drawer,lookup);
                phase=next;
                verify(lookup);
                held=false;
            } catch (RuntimeException disputed) {
                throw new IllegalStateException(INVALID,disputed);
            }
        }

        private void verify(HolderLookup.Provider lookup) {
            var expected=new CompoundTag();
            if (bought()) expected.putUUID("FrontierFarm_"+q.farmer(),id("buy"));
            require(expected.equals(data),INVALID);
            int coins=0;
            for (int i=0;i<SIZE;i++) {
                var s=bag.getItem(i);
                if (phase==Phase.BOUGHT && i==0) {
                    require(s.getCount()==q.count() && KitchenTfc.is(s,q.item()) && !CourierFood.sealed(s),INVALID);
                    long date=CourierFood.date(s.save(lookup));
                    require(date==q.date() || date==CourierFood.ROTTEN && CourierFood.inspect(s,q.date())==CourierFood.State.SPOILED,INVALID);
                } else if (!s.isEmpty()) {
                    require(funded() && spur(s)>=0 && s.getCount()<=s.getMaxStackSize(),INVALID);
                    coins+=s.getCount();
                }
            }
            require(coins==(funded()?q.total():0),INVALID);
        }

        CompoundTag save(HolderLookup.Provider lookup) {
            var t=new CompoundTag();
            t.putUUID("Order",order);
            t.put("Point",point.write());
            t.put("Quote",q.save());
            t.putString("Phase",phase.name());
            t.putBoolean("Held",held);
            t.put("Wallet",data.copy());
            t.put("Cargo",FarmInventory.copy(bag,SIZE,KitchenTrade::spur).snapshot(lookup));
            return t;
        }
    }

    static Wallet read(CompoundTag t,HolderLookup.Provider lookup) {
        var point=t.getCompound("Point");
        require(t.hasUUID("Order") && point.hasUUID("Town") && point.hasUUID("Owner") && point.hasUUID("Cook")
                && point.hasUUID("Vacancy") && point.hasUUID("Seal"),INVALID);
        var w=create(t.getUUID("Order"),DiningRoom.Counter.read(point),Quote.read(t.getCompound("Quote")));
        w.phase=Phase.valueOf(t.getString("Phase"));
        w.held=t.getBoolean("Held");
        w.data.merge(t.getCompound("Wallet").copy());
        var canonical=t.copy();
        for (var entry:SettlementData.rows(canonical,"Cargo",SIZE)) {
            var row=(CompoundTag)entry;
            int slot=row.getInt("Slot");
            var image=row.getCompound("Stack");
            var stack=ItemStack.parse(lookup,image.copy()).orElseThrow(()->new IllegalArgumentException(INVALID));
            require(slot>=0 && slot<SIZE && w.bag.getItem(slot).isEmpty() && stack.getCount()<=stack.getMaxStackSize()
                    && CourierFood.validImage(image,stack,lookup),INVALID);
            row.put("Stack",stack.save(lookup));
            w.bag.setItem(slot,stack);
        }
        require(canonical.equals(w.save(lookup)),INVALID);
        if (!w.held) w.verify(lookup);
        return w;
    }
}
