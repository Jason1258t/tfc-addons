package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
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

    private record Terms(Territory.Parcel field,LandReview.Site site,BlockPos selected,int choice,
                         List<LandReview.Site> sites,List<Territory.Parcel> parcels,FieldCapacity.Quote load,
                         List<BlockState> soil,Map<FieldCrop,Integer> seeds,int sticks,FarmTax.Rates tax,UUID prior) {}
    record Offer(long nonce,long expires,UUID order,Terms terms,WeakReference<Mob> farmer,
                 WeakReference<ChestBlockEntity> chest) {
        boolean matches(Request q,long now) {
            return nonce!=0 && q.revision()==nonce && now<expires && terms.field.id().equals(q.id())
                    && terms.selected.equals(q.first()) && terms.choice==q.choice();
        }
    }

    private static Map<FieldCrop,Integer> seeds(Container chest) {
        var stock=new EnumMap<FieldCrop,Integer>(FieldCrop.class);
        for (int i=1;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (stack.isEmpty() || stack.getCount()>stack.getMaxStackSize()) continue;
            for (var crop:FieldCrop.values()) if (crop.seed(stack)) {
                stock.merge(crop,stack.getCount(),Integer::sum);
                break;
            }
        }
        return Map.copyOf(stock);
    }

    private static int supports(Container chest,net.minecraft.core.HolderLookup.Provider lookup) {
        int count=0;
        for (int i=2;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (FieldCrop.support(stack,lookup)) count+=stack.getCount();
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
        int cycles=LandBook.harvests(q.choice());
        boolean surplus=LandBook.surplus(q.choice());
        boolean prefer=LandBook.grainFirst(q.choice());
        require(q.first().equals(q.last()) && cycles>=1 && cycles<=FarmPlan.MAX_CYCLES,CHANGED);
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
                    && p.core().equals(menu.corePos())) sites.add(s);
        });
        var selected=sites.stream().filter(s->Territory.columns(s.beds()).contains(q.first())).toList();
        require(selected.size()==1,"Выберите грядку с действующим уходом");
        var site=selected.getFirst();
        var groups=new ArrayList<LandReview.Site>();
        var parcels=new ArrayList<Territory.Parcel>();
        var points=new ArrayList<BlockPos>();
        for (var s:sites) {
            require(s.plot().work().equals(site.plot().work()),CHANGED);
            if (s.layout()>=33) continue; // An explicit strip needs its own team and measured load.
            require(s.beds().stream().allMatch(level::hasChunkAt),"Загрузите все поля фермера");
            // A planted field still gets water, but cannot be enrolled for a second sowing.
            if (s.beds().stream().anyMatch(pos->!level.isEmptyBlock(pos.above()))) continue;
            var id=land.field(field.town(),field.owner(),site.farmer(),s.beds(),s.outlet(),false);
            require(id!=null && (s!=site || field.id().equals(id)),CHANGED);
            groups.add(s);
            parcels.add(land.at(s.beds().getFirst()));
            points.addAll(s.beds());
        }
        require(groups.contains(site),"Для посева выберите пустое поле");
        var beds=List.copyOf(points);
        require(!beds.isEmpty() && beds.size()<=FarmPlan.MAX_PLOTS,"Проверьте размер полей фермера");
        var access=FieldAccess.check(level,site.plot(),c.actor());
        require(access!=null,"Проверьте фермера и его рабочий сундук");
        var load=FieldCapacity.quote(access.chest(),groups.stream().map(LandReview.Site::beds).toList(),List.of());
        load.require();
        var previous=FieldWork.view(level,site.farmer());
        var order=assign?offer.order():UUID.randomUUID();
        boolean hasGrain=groups.stream().anyMatch(s->FieldLayout.grain(s.layout()));
        require(!prefer || hasGrain,"Для приоритета злаков нужно свободное зерновое поле");
        FieldWork.fromBook(c.actor(),menu.corePos(),site.farmer(),beds,cycles,order,true,prefer,surplus);
        var seeds=seeds(access.chest());
        int sticks=supports(access.chest(),level.registryAccess());
        var tax=surplus?FarmTax.read(c.core().getPersistentData(),now/24000L):null;
        var terms=new Terms(field,site,q.first(),q.choice(),List.copyOf(groups),List.copyOf(parcels),load,
                beds.stream().map(level::getBlockState).toList(),seeds,sticks,tax,previous==null?null:previous.order());
        if (assign) {
            require(terms.equals(offer.terms) && offer.farmer.get()==access.npc() && offer.chest.get()==access.chest(),CHANGED);
            var plan=FieldWork.fromBook(c.actor(),menu.corePos(),site.farmer(),beds,cycles,order,false,prefer,surplus);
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
        out.putInt("Cycles",cycles);
        out.putBoolean("PreferGrain",prefer);
        out.putBoolean("Surplus",surplus);
        out.putInt("Fields",groups.size());
        var locations=groups.stream().map(s->s.beds().getFirst().toShortString()+" ("+s.beds().size()+")")
                .collect(java.util.stream.Collectors.joining(" / "));
        String policy=prefer?"На зерновом поле сначала ячмень. Если нет семян или не подходит климат, допустимы овощи. ":"Свободный выбор культур. ";
        String trade=surplus?"В продажу идут только излишки моркови и капусты. Фермер оставляет по 2 свежих овоща каждого вида и продаёт до "
                +FreeFarmCounter.TERMS.limit()+" шт. по "+FreeFarmCounter.TERMS.unitSpur()+" spur. Налог сейчас "
                +tax.current()/100.0+" %"+(tax.next()<0?"":", со следующего периода "+tax.next()/100.0+" %")+". ":"Урожай останется в хозяйстве. ";
        var stock=new StringJoiner(" · ");
        for (var crop:FieldCrop.values()) stock.add(crop.label+" "+seeds.getOrDefault(crop,0));
        out.putString("Estimate","Грядок "+beds.size()+". Морковь, капуста и ячмень · сборов с грядки "+cycles+" (1–16)."
                +" Фермер сверяет срок созревания с прогнозом погоды на поле."
                +" Томат и тыкву собирает без лимита, пока растение живо и следующему урожаю хватит подходящей погоды."
                +" В книге можно остановить сбор на отдельной грядке. Уже собранное фермер доставит в сундук."
                +"\n"+trade+policy+"Пустых полей "+groups.size()+" · "+locations+". "+load.summary()
                +". Семена в сундуке · "+stock+". Обычные палки с ячейки 3 · "+sticks
                +". Фермер выбирает культуру по климату и запасам. Если семян не хватит, подождёт."
                +"\nНа каждый томат нужна одна палка при посадке и свободный блок над растением. Спелые томаты собирают по ПКМ, сохраняя куст."
                +" Для плода тыквы нужна свободная почва сбоку, вне грядок и в границах поселения."
                +" После последнего сбора томат и тыква остаются на грядках.");
    }
}
