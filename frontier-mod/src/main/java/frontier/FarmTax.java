package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The farmer's ledger closes the old period at its own rate before accepting the next one. */
final class FarmTax {
    private static final String RATE="FrontierIndependentTaxBps", NEXT=RATE+"Next", FROM=RATE+"From";
    private static final String INVALID="Проверьте ставку налога на хозяйства";
    private static final String CHANGED="Расчётный период или ставка изменились. Обновите книгу";
    private FarmTax() {}

    record Rates(long period,int current,int next) {
        Rates {
            require(period>=0 && current>=0 && current<=10000 && next>=-1 && next<=10000,INVALID);
        }
        void schedule(CompoundTag data,int bps) {
            require(bps>=0 && bps<=10000 && period<Long.MAX_VALUE && equals(read(data,period)),CHANGED);
            data.putInt(RATE,current);
            if (bps==current) {
                data.remove(NEXT);
                data.remove(FROM);
            } else {
                data.putInt(NEXT,bps);
                data.putLong(FROM,period+1);
            }
        }
    }

    static Rates read(CompoundTag data,long period) {
        require(!data.contains(RATE) || data.contains(RATE,Tag.TAG_INT),INVALID);
        int current=data.contains(RATE)?data.getInt(RATE):1000;
        var base=new Rates(period,current,-1);
        if (!data.contains(NEXT) && !data.contains(FROM)) return base;
        require(data.contains(RATE) && data.contains(NEXT,Tag.TAG_INT) && data.contains(FROM,Tag.TAG_LONG)
                && data.getLong(FROM)>0 && data.getInt(NEXT)>=0,INVALID);
        return data.getLong(FROM)<=period?new Rates(period,data.getInt(NEXT),-1)
                :new Rates(period,current,data.getInt(NEXT));
    }

    record Offer(UUID town,Rates rates,long signature,long expires) {
        boolean matches(Request q,UUID id,Rates current,long now) {
            return q.action()==FARM_TAX_SET && town.equals(id) && rates.equals(current)
                    && now<expires && signature!=0 && signature==q.revision() && q.choice()>=0 && q.choice()<=100;
        }
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.taxOffer;
        menu.taxOffer=null;
        var core=c.core().getBlockPos();
        require(menu.containerId==q.menu() && menu.corePos().equals(core) && menu.stillValid(c.actor())
                && c.town().owner().equals(c.actor().getUUID()) && SettlementService.hiringOpen(c.core())
                && core.equals(q.center()) && core.equals(q.first()) && core.equals(q.last()) && LandBook.NONE.equals(q.id()),
                "Откройте книгу своего поселения");
        long now=c.level().getGameTime();
        var data=c.core().getPersistentData();
        var rates=read(data,now/24000L);
        if (q.action()==FARM_TAX_SET) {
            require(offer!=null && offer.matches(q,c.town().id(),rates,now),CHANGED);
            FreeFarmCounter.rate(c.actor(),core,q.choice()*100);
            rates=read(data,now/24000L);
        } else {
            require(q.action()==FARM_TAX_VIEW && q.choice()==0 && q.revision()==0,CHANGED);
            long signature=UUID.randomUUID().getLeastSignificantBits();
            menu.taxOffer=new Offer(c.town().id(),rates,signature,now+1200);
            out.putLong("Signature",signature);
        }
        out.putLong("Period",rates.period());
        out.putInt("Rate",rates.current());
        out.putInt("NextRate",rates.next());
        out.putLong("TicksLeft",24000L-now%24000L);
    }
}
