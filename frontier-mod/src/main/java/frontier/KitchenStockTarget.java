package frontier;

import frontier.KitchenTrade.Quote;
import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import static frontier.Territory.require;

/** Ingredient targets only. Each alternative is for one trip, never an instruction to buy every row. */
final class KitchenStockTarget {
    private KitchenStockTarget() {}
    private static final String CARROT=KitchenTfc.INPUTS.get(0),CABBAGE=KitchenTfc.INPUTS.get(2);
    private static final int MAX_BATCHES=16;
    private static final long MAX_PRICE=3;

    record Stock(int carrots,int cabbages,int spaces) {
        Stock { require(carrots>=0 && cabbages>=0 && spaces>=0,"Проверьте запас кухни"); }
        int batches() { return Math.min(carrots/2,cabbages); }
        int missing(String item,int batches) {
            require(batches>=0 && batches<=MAX_BATCHES,"Укажите запас до 16 варок");
            if (CARROT.equals(item)) return Math.max(0,2*batches-carrots);
            if (CABBAGE.equals(item)) return Math.max(0,batches-cabbages);
            throw new IllegalArgumentException("Для супа нужны морковь и капуста");
        }

        // A delivery occupies an empty slot. Keep both money and space for the complementary crop,
        // even when its farmer has not put it up for sale yet.
        int affordable(int target,long budget) {
            require(target>=0 && target<=MAX_BATCHES,"Укажите запас до 16 варок");
            int cap=FreeFarmCounter.TERMS.limit();
            for (int n=target;n>batches();n--) {
                int a=missing(CARROT,n),b=missing(CABBAGE,n);
                if ((a+b)*FreeFarmCounter.TERMS.unitSpur()<=budget
                        && Math.ceilDiv(a,cap)+Math.ceilDiv(b,cap)<=spaces) return n;
            }
            return 0;
        }
    }

    private static boolean fresh(ItemStack item,String id) {
        return KitchenTfc.is(item,id) && KitchenTfc.fresh(item);
    }

    private static int packed(FarmInventory image,String id) {
        // A small TFC vessel has four slots. Never spin or inflate the count on a broken extraction hook.
        for (int count=0;count<=4*Item.ABSOLUTE_MAX_STACK_SIZE;count++)
            if (KitchenVessel.take(image,1,id,KitchenStockTarget::fresh).isEmpty()) return count;
        throw new IllegalStateException("Сверьте содержимое малого сосуда");
    }

    /** Caller authorizes the named kitchen. Only a stream-detached pantry is ever opened or sampled. */
    static Stock inspect(ServerLevel level,ChestBlockEntity till) {
        require(level.getServer().isSameThread() && till.getLevel()==level && !till.isRemoved()
                && level.hasChunkAt(till.getBlockPos()) && level.getBlockEntity(till.getBlockPos())==till
                && till.getLootTable()==null,"Проверьте кухонный сундук");
        var copy=KitchenReadiness.pantryCopy(level,till);
        int carrots=0,cabbages=0,spaces=0;
        for (int i=0;i<copy.getContainerSize();i++) {
            var stack=copy.getItem(i);
            if (stack.isEmpty()) {spaces++;continue;}
            if (stack.getCount()>stack.getMaxStackSize()) continue;
            // Each chest slot is independent. A loose stack has a single date; test one unit.
            var image=FarmInventory.copy(new SimpleContainer(stack),1,ignored->-1);
            if (KitchenTfc.is(stack,CARROT) || KitchenTfc.is(stack,CABBAGE)) {
                boolean carrot=KitchenTfc.is(stack,CARROT);
                if (KitchenVessel.ingredient(image,1,carrot?CARROT:CABBAGE,KitchenStockTarget::fresh).isEmpty()) continue;
                if (carrot) carrots+=stack.getCount(); else cabbages+=stack.getCount();
            } else if (stack.getCount()==1) {
                // Extraction itself can change age. Count only servings that remain usable after it.
                carrots+=packed(image,CARROT);
                cabbages+=packed(image,CABBAGE);
            }
        }
        return new Stock(carrots,cabbages,spaces);
    }

    private static int priority(Stock stock,Quote q) {
        int need=stock.missing(q.item(),stock.batches()+1);
        return need==0?2:q.count()>=need?0:1;
    }

    static List<Quote> rank(BlockPos store,Stock stock,int target,long budget,List<Quote> lots) {
        int goal=stock.affordable(target,budget);
        if (goal==0) return List.of();
        var result=new ArrayList<Quote>();
        for (var lot:lots) {
            if (lot.unitSpur()>MAX_PRICE) continue;
            int count=Math.min(stock.missing(lot.item(),goal),lot.count());
            if (count<=0 || lot.unitSpur()*count>budget) continue;
            // Avoid consuming the last slot needed to complete the next batch with a partial lot.
            int next=stock.batches()+1;
            String other=CARROT.equals(lot.item())?CABBAGE:CARROT;
            int keep=(stock.missing(other,next)>0?1:0)+(stock.missing(lot.item(),next)>count?1:0);
            if (stock.spaces()<=keep) continue;
            result.add(new Quote(lot.farmer(),lot.work(),lot.lot(),lot.item(),lot.date(),count,lot.unitSpur()));
        }
        result.sort(Comparator.comparingInt((Quote q)->priority(stock,q))
                .thenComparing(Comparator.comparingLong(Quote::date).reversed())
                .thenComparingInt(q->q.work().distManhattan(store)).thenComparing(Quote::farmer).thenComparing(Quote::lot));
        return List.copyOf(result);
    }

    static List<Quote> offers(Context c,DiningRoom.Counter point,Stock stock,int batches,long availableSpur) {
        if (stock.affordable(batches,availableSpur)==0) return List.of();
        var l=c.level();
        var town=c.town();
        var actor=c.actor();
        require(l.getServer().isSameThread() && actor.serverLevel()==l && actor.isAlive() && !actor.isSpectator()
                && actor.mayBuild() && town.owner().equals(actor.getUUID()) && town.id().equals(point.town())
                && point.owner().equals(town.owner()) && c.core().getBlockPos().asLong()==town.core()
                && point.equals(DiningRoom.registered(l,point.store()))
                && DiningRoom.open(l,town.id(),point.cook(),point.store()),"Проверьте прилавок кухни и владельца");
        var offers=new ArrayList<Quote>();
        for (var person:town.settlers()) {
            var farmer=person.npc();
            if (town.independent(farmer)==null || !farmer.equals(person.lotOwner())) continue;
            var work=BlockPos.of(person.work());
            if (work.getY()!=point.store().getY() || !l.hasChunkAt(work) || !l.getWorldBorder().isWithinBounds(work)
                    || !l.mayInteract(actor,work) || !CourierAccess.permitted(l,actor,new BlockPos[]{work})) continue;
            try {
                var quote=KitchenTrade.quote(l,point,farmer,1);
                if (!work.equals(quote.work()) || quote.unitSpur()>MAX_PRICE || stock.missing(quote.item(),batches)==0) continue;
                var view=FarmMarket.view(l,farmer);
                if (view==null || !quote.lot().equals(view.lot())) continue;
                int available=view.available(FreeFarmCounter.TERMS);
                if (available>0) offers.add(new Quote(farmer,work,quote.lot(),quote.item(),quote.date(),available,quote.unitSpur()));
            } catch (IllegalArgumentException|IllegalStateException unavailable) {
                // A missing trader, disputed receipt or unsuitable lot is not an available offer.
            }
        }
        return rank(point.store(),stock,batches,availableSpur,offers);
    }
}
