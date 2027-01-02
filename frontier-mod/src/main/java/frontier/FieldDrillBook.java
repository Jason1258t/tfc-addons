package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** One signed field, one straight pass. The server discovers the team or the completed seed debit. */
final class FieldDrillBook {
    private static final String CHANGED="Условия изменились. Снова осмотрите полосу и рассчитайте поручение";
    private static final String FIELD="Выберите грядку на своей действующей полосе для сеялки";
    private static final String PASS="Нужен завершённый проход сеялки с шестью подтверждёнными посадками";
    private FieldDrillBook() {}

    record Strip(BlockPos first,Direction heading) {
        BlockPos hitch() { return first.above(); }
        BlockPos drill() { return hitch().relative(heading,-2); }
    }

    static Strip strip(int layout,List<BlockPos> beds) {
        require(layout>=33 && FieldLayout.valid(layout) && beds.size()==6,FIELD);
        var plan=FieldLayout.restore(layout,beds);
        require(plan.design()==FieldLayout.Design.DRILL,FIELD);
        return new Strip(plan.drillStart(),plan.heading());
    }

    private record Team(AbstractHorse horse,Entity drill) {}
    private record Terms(Territory.Parcel field,LandReview.Site site,SowingLane lane,UUID previous,
                         List<BlockState> ground,FarmTax.Rates tax) {}
    record Offer(long nonce,long expires,Request preview,Terms terms,WeakReference<Entity> farmer,
                 WeakReference<BlockEntity> chest,WeakReference<Entity> horse,WeakReference<Entity> drill,
                 ItemStack seed,List<WeakReference<BlockEntity>> crops) {
        boolean matches(Request q,long now) {
            return q.action()==DRILL_ASSIGN && nonce!=0 && nonce==q.revision() && now<expires && preview.id().equals(q.id())
                    && preview.menu()==q.menu() && preview.choice()==q.choice() && preview.center().equals(q.center())
                    && preview.first().equals(q.first()) && preview.last().equals(q.last());
        }

        boolean current(Terms now,FieldAccess access,Team team,List<BlockEntity> plants) {
            if (!terms.equals(now) || farmer.get()!=access.npc() || chest.get()!=access.chest()
                    || crops.size()!=plants.size()) return false;
            for (int i=0;i<plants.size();i++) if (crops.get(i).get()!=plants.get(i)) return false;
            return team==null || horse.get()==team.horse && drill.get()==team.drill
                    && ItemStack.matches(seed,((Container)team.drill).getItem(0));
        }
    }

    private static boolean centered(Entity e,BlockPos pos) {
        return e.isAlive() && Math.abs(e.getX()-pos.getX()-.5)<.2 && Math.abs(e.getY()-pos.getY())<.25
                && Math.abs(e.getZ()-pos.getZ()-.5)<.5;
    }

    private static Team find(Context c,Strip strip) {
        var horses=c.level().getEntitiesOfClass(AbstractHorse.class,new AABB(strip.hitch()),
                h->centered(h,strip.hitch()) && BuiltInRegistries.ENTITY_TYPE.getKey(h.getType()).toString().equals("tfc:horse"));
        var drills=c.level().getEntitiesOfClass(Entity.class,new AABB(strip.drill()),
                e->centered(e,strip.drill()) && BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().startsWith("tfcastikorcarts:seed_drill/"));
        require(horses.size()==1 && drills.size()==1
                && HorseTeam.canClaim(c.actor(),horses.getFirst(),drills.getFirst(),strip.hitch()),
                "Поставьте одну свободную приручённую лошадь без поводка на "+strip.hitch().toShortString()
                        +" и одну свободную сеялку на "+strip.drill().toShortString());
        return new Team(horses.getFirst(),drills.getFirst());
    }

    private static SowingLane sow(Context c,LandReview.Site site,Strip strip,Team team,UUID order) throws ReflectiveOperationException {
        var p=site.plot();
        var crop=SowingLane.loadedCrop(team.drill);
        String stock="Нужно ровно 6 семян ячменя или капусты в первой ячейке сеялки. Остальные оставьте пустыми";
        require(crop!=null,stock);
        var lane=new SowingLane(order,p.town(),p.owner(),p.farmer(),team.horse.getUUID(),team.drill.getUUID(),
                p.core(),p.work(),strip.first,strip.heading,2,crop);
        require(lane.inventory(team.drill)==lane.total(),stock);
        require(lane.aligned(team.horse,team.drill),"Выровняйте лошадь и сеялку по центру полосы");
        SowingJob.visitActive(c.level(),other->require(!lane.overlaps(other),"Полоса или упряжка занята"));
        require(lane.free(c.level()) && lane.access(c.actor())!=null,"Проверьте доступ и дождитесь готовности полосы");
        require(lane.field(c.level(),false)!=null,FIELD);
        var survey=lane.survey(c.actor());
        require(survey.mask()==0,"На полосе уже есть посевы");
        require(survey.problem()==null,"Проверьте проезд, пашню, влажность и климат для "+crop.genitive);
        return lane;
    }

    private static SowingLane harvest(Context c,LandReview.Site site,Strip strip,List<BlockEntity> plants) throws ReflectiveOperationException {
        var level=c.level();
        var p=site.plot();
        var plant=level.getBlockEntity(strip.hitch());
        require(plant!=null,PASS);
        var mark=SownStrip.marker(plant);
        require(mark.hasUUID("FrontierDrillOrder"),PASS);
        var lane=SowingJob.completed(level,mark.getUUID("FrontierDrillOrder"));
        require(lane.owner().equals(p.owner()) && lane.town().equals(p.town()) && lane.core().equals(p.core())
                && lane.farmer().equals(p.farmer()) && lane.work().equals(p.work()) && lane.first().equals(strip.first)
                && lane.heading()==strip.heading && lane.length()==2,PASS);
        require(!SowingJob.busy(level,p.farmer()) && !Earthworks.blocks(level,p.farmer(),site.beds()::contains),
                "Дождитесь завершения работ на полосе");
        var jobs=new ArrayList<FieldLedger.Job>();
        for (var soil:SownStrip.soils(lane)) {
            var bed=new FieldAccess.Plot(lane.order(),p.town(),p.owner(),p.farmer(),p.core(),p.work(),soil,false);
            require(!SowingJob.reserved(level,soil) && SownStrip.matches(level,bed),PASS);
            plants.add(level.getBlockEntity(bed.plant()));
            jobs.add(SownStrip.inspect(level,bed,lane.crop()));
        }
        FieldLedger.get(level).checkAvailable(new FarmPlan(jobs,1,true));
        return lane;
    }

    static String harvestEstimate(FieldCrop crop,FarmTax.Rates tax) {
        String action="Уборка вручную · "+crop.label+" · 6 грядок\nОдин сбор без повторного сева.\n";
        if (tax==null) return action+"Весь урожай и семена останутся в хозяйстве.";
        return action+"В запасе останутся 2 свежих кочана и все семена.\nИз нового сбора на продажу до "
                +FreeFarmCounter.TERMS.limit()+" шт. по "+FreeFarmCounter.TERMS.unitSpur()+" spur."
                +"\nНалог сейчас "+tax.current()/100.0+" %."
                +(tax.next()<0?"":" Со следующего периода "+tax.next()/100.0+" %.");
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу фактории");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.drillOffer;
        menu.drillOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        var level=c.level();
        long now=level.getGameTime();
        boolean assign=q.action()==DRILL_ASSIGN;
        boolean harvest=LandBook.drillHarvest(q.choice());
        boolean surplus=LandBook.surplus(q.choice());
        require(q.first().equals(q.last()) && (q.choice()==0 || harvest)
                && (assign?offer!=null && offer.matches(q,now):q.action()==DRILL_QUOTE),CHANGED);
        var land=Territory.get(level);
        var field=land.at(q.first());
        require(field!=null && field.kind()==Territory.Kind.FIELD && field.state()==Territory.State.ACTIVE
                && field.owner().equals(c.actor().getUUID()) && field.town().equals(c.town().id())
                && field.id().equals(q.id()) && (assign?offer.terms.field.equals(field):field.version()==q.revision()),FIELD);
        var sites=new ArrayList<LandReview.Site>();
        Earthworks.visitSites(level,s->{
            var p=s.plot();
            if (s.layout()>=33 && s.farmer().equals(field.operator()) && p.owner().equals(field.owner())
                    && p.town().equals(field.town()) && p.core().equals(menu.corePos())
                    && Territory.columns(s.beds()).contains(q.first())) sites.add(s);
        });
        require(sites.size()==1,FIELD);
        var site=sites.getFirst();
        require(field.id().equals(land.field(field.town(),field.owner(),site.farmer(),site.beds(),site.outlet(),false)),FIELD);
        var strip=strip(site.layout(),site.beds());
        var access=FieldAccess.check(level,site.plot(),c.actor());
        require(access!=null && site.beds().stream().allMatch(pos->level.hasChunksAt(pos.offset(-4,-1,-4),pos.offset(4,1,4))
                && FieldAccess.check(level,site.plot().at(pos),c.actor())!=null),"Проверьте доступ к полю, фермеру и его сундуку");
        var ledger=FieldLedger.get(level);
        ledger.mutable();
        var previous=ledger.jobs.get(site.farmer());
        var data=access.chest().getPersistentData();
        require(previous==null?!data.contains("FrontierFieldOrder") && !data.contains("FrontierFieldStep")
                :previous.matches(data) && previous.plan.done(),"Проверьте предыдущее поручение фермера");
        var plants=new ArrayList<BlockEntity>();
        require(harvest || level.mayInteract(c.actor(),strip.hitch()) && level.mayInteract(c.actor(),strip.drill())
                && CourierAccess.permitted(level,c.actor(),new BlockPos[]{strip.hitch(),strip.drill()}),FIELD);
        var team=harvest?null:find(c,strip);
        SowingLane lane;
        try {
            lane=harvest?harvest(c,site,strip,plants):sow(c,site,strip,team,assign?offer.terms.lane.order():UUID.randomUUID());
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            throw new IllegalStateException("Недоступны данные сеялки или TFC",unavailable);
        }
        require(!surplus || FieldWork.canSellStrip(lane.crop(),lane.total()),"Ячмень остаётся в хозяйстве");
        var tax=surplus?FarmTax.read(c.core().getPersistentData(),now/24000L):null;
        var terms=new Terms(field,site,lane,previous==null?null:previous.plot.order(),
                site.beds().stream().map(level::getBlockState).toList(),tax);
        if (assign) {
            require(offer.current(terms,access,team,plants),CHANGED);
            if (harvest) FieldWork.adoptSowing(c.actor(),lane.core(),lane.farmer(),lane.order(),surplus,surplus);
            else SowingJob.assign(c.actor(),lane.core(),lane.farmer(),lane.order(),lane.horse(),lane.drill(),
                    lane.first(),lane.heading(),lane.length());
            out.putUUID("Order",lane.order());
        } else {
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.drillOffer=new Offer(nonce,now+1200,q,terms,new WeakReference<>(access.npc()),new WeakReference<>(access.chest()),
                    new WeakReference<>(harvest?null:team.horse),new WeakReference<>(harvest?null:team.drill),
                    harvest?ItemStack.EMPTY:((Container)team.drill).getItem(0).copy(),plants.stream().map(WeakReference::new).toList());
            out.putLong("Signature",nonce);
        }
        out.putLong("Pos",q.first().asLong());
        out.putUUID("Parcel",field.id());
        out.putLong("Version",field.version());
        out.putLong("Work",lane.work().asLong());
        out.putInt("Beds",lane.total());
        out.putLong("First",lane.first().asLong());
        out.putLong("HorsePos",strip.hitch().asLong());
        out.putLong("DrillPos",strip.drill().asLong());
        out.putString("Heading",lane.heading().getName());
        out.putString("Crop",lane.crop().id);
        out.putBoolean("Harvest",harvest);
        out.putBoolean("Surplus",surplus);
        String way=lane.heading()==Direction.SOUTH?"на юг":"на север";
        out.putString("Estimate",harvest?harvestEstimate(lane.crop(),tax)
                :"Один проход "+way+" · 6 семян "+lane.crop().genitive+". Лошадь "+strip.hitch().toShortString()
                +" · сеялка "+strip.drill().toShortString()+". После прохода отдельно поручите уборку.");
    }
}
