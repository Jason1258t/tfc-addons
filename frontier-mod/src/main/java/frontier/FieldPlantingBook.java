package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The grower chooses a crop on arrival. The owner authorizes a finite number of harvests on exact beds. */
final class FieldPlantingBook {
    private static final String CHANGED="Условия изменились. Снова рассчитайте посев";
    private FieldPlantingBook() {}

    private record Terms(Territory.Parcel field,LandReview.Site site,BlockPos selected,int cycles,
                         List<BlockState> soil,int carrots,int cabbages,UUID prior) {}
    record Offer(long nonce,long expires,UUID order,Terms terms,WeakReference<Mob> farmer,
                 WeakReference<ChestBlockEntity> chest) {
        boolean matches(Request q,long now) {
            return nonce!=0 && q.revision()==nonce && now<expires && terms.field.id().equals(q.id())
                    && terms.selected.equals(q.first()) && terms.cycles==q.choice();
        }
    }

    private static int seeds(Container chest,FieldCrop crop) {
        int count=0;
        for (int i=1;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (crop.seed(stack) && stack.getCount()<=stack.getMaxStackSize()) count+=stack.getCount();
        }
        return count;
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу фактории");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.plantingOffer;
        menu.plantingOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        var level=c.level();
        long now=level.getGameTime();
        boolean assign=q.action()==PLANT_ASSIGN;
        require(q.first().equals(q.last()) && q.choice()>=1 && q.choice()<=FarmPlan.MAX_CYCLES,CHANGED);
        require(assign ? offer!=null && offer.matches(q,now) : q.action()==PLANT_QUOTE,CHANGED);
        var land=Territory.get(level);
        var field=land.at(q.first());
        require(field!=null && field.kind()==Territory.Kind.FIELD && field.state()==Territory.State.ACTIVE
                && field.owner().equals(c.actor().getUUID()) && field.town().equals(c.town().id())
                && field.id().equals(q.id()) && (assign || field.version()==q.revision()),CHANGED);
        var sites=new ArrayList<LandReview.Site>();
        Earthworks.visitSites(level,s->{
            var p=s.plot();
            if (s.farmer().equals(field.operator()) && p.owner().equals(field.owner()) && p.town().equals(field.town())
                    && p.core().equals(menu.corePos()) && Territory.columns(s.beds()).contains(q.first())) sites.add(s);
        });
        require(sites.size()==1,"Выберите грядку с действующим уходом");
        var site=sites.getFirst();
        var beds=site.beds();
        require(!beds.isEmpty() && beds.size()<=FarmPlan.MAX_PLOTS,"Для пешего посева нужно от 1 до 8 грядок в поручении по уходу");
        require(field.id().equals(land.field(field.town(),field.owner(),site.farmer(),beds,site.outlet(),false)),CHANGED);
        var access=FieldAccess.check(level,site.plot(),c.actor());
        require(access!=null,"Проверьте фермера и его рабочий сундук");
        var previous=FieldWork.view(level,site.farmer());
        var order=assign?offer.order():UUID.randomUUID();
        FieldWork.preview(c.actor(),menu.corePos(),site.farmer(),beds,q.choice(),order);
        int carrots=seeds(access.chest(),FieldCrop.CARROT);
        int cabbages=seeds(access.chest(),FieldCrop.CABBAGE);
        var terms=new Terms(field,site,q.first(),q.choice(),beds.stream().map(level::getBlockState).toList(),
                carrots,cabbages,previous==null?null:previous.order());
        if (assign) {
            require(terms.equals(offer.terms) && offer.farmer.get()==access.npc() && offer.chest.get()==access.chest(),CHANGED);
            var plan=FieldWork.plan(c.actor(),menu.corePos(),site.farmer(),beds,q.choice(),false,order);
            out.putUUID("Order",plan.order());
        } else {
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.plantingOffer=new Offer(nonce,now+1200,order,terms,new WeakReference<>(access.npc()),new WeakReference<>(access.chest()));
            out.putLong("Signature",nonce);
        }
        out.putLong("Pos",q.first().asLong());
        out.putUUID("Parcel",field.id());
        out.putLong("Version",field.version());
        out.putLong("Work",site.plot().work().asLong());
        out.putInt("Beds",beds.size());
        out.putInt("Cycles",q.choice());
        out.putString("Estimate","Грядок "+beds.size()+" · сборов с каждой "+q.choice()+" · всего "+(beds.size()*q.choice())
                +". Семена в сундуке · морковь "+carrots+" · капуста "+cabbages+
                ". Фермер выбирает культуру по климату и запасам. Урожай оставит в хозяйстве. Если семян не хватит, подождёт.");
    }
}
