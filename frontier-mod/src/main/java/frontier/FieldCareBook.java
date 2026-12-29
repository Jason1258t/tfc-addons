package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The map supplies the corners. Only the server quotes earthworks and commits an instruction. */
final class FieldCareBook {
    private static final String CHANGED="Условия изменились. Снова рассчитайте уход за полем";
    private FieldCareBook() {}

    private record Terms(UUID town,UUID owner,UUID farmer,BlockPos work,BlockPos first,BlockPos last,
                         BlockPos valve,int bounds,LandReview.Site previous,Territory.Parcel field,
                         Territory.Parcel inlet,List<BlockState> surface,String estimate) {}

    record Offer(long nonce,long expires,Terms terms,WeakReference<Mob> farmer,
                 WeakReference<ChestBlockEntity> chest,WeakReference<IrrigationValve> valve) {
        boolean matches(Request q,long now) {
            return q.action()==CARE_ASSIGN && nonce!=0 && q.revision()==nonce && now<expires
                    && terms.first.equals(q.first()) && terms.last.equals(q.last()) && terms.valve.equals(q.center())
                    && terms.bounds==q.choice() && terms.farmer.equals(q.id());
        }
    }

    private static List<BlockPos> beds(Context c,Request q) {
        var a=q.first();
        var b=q.last();
        long area=(1+Math.abs((long)a.getX()-b.getX()))*(1+Math.abs((long)a.getZ()-b.getZ()));
        require(a.getY()==b.getY() && area<=WaterPlan.LIMIT,"Выберите A и B на высоте пашни. Нужны 1–36 грядок");
        var level=c.level();
        var land=Territory.get(level);
        var cells=BlockPos.betweenClosedStream(a,b).map(BlockPos::immutable).toList();
        for (var p:cells) {
            require(level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p) && level.hasChunkAt(p)
                    && land.inside(c.town().id(),p) && p.closerThan(c.core().getBlockPos(),64)
                    && level.mayInteract(c.actor(),p),"Проверьте границы и доступ к полю");
            var parcel=land.at(p);
            require(parcel==null || parcel.kind()==Territory.Kind.FIELD && parcel.state()==Territory.State.ACTIVE
                    && parcel.owner().equals(c.actor().getUUID()) && parcel.town().equals(c.town().id()),
                    "Часть земли занята или готовится к сносу");
        }
        require(CourierAccess.permitted(level,c.actor(),cells.toArray(BlockPos[]::new)),"Нет доступа к грядкам");
        var pending=LandReview.pending(c.actor(),c.core().getBlockPos());
        for (var old:pending) if (!java.util.Collections.disjoint(old.beds(),cells)
                || q.action()!=CARE_LIST && q.id().equals(old.farmer())) {
            throw new IllegalArgumentException("Для прежнего поручения нужна сверка. Осмотрите грядку "
                    +old.beds().getFirst().toShortString()+" через «Осмотреть точку A», затем нажмите «Сверить поле»");
        }
        var survey=LandSurvey.get(level);
        for (var p:Territory.columns(cells)) if (survey.at(p)!=null)
            throw new IllegalArgumentException("Находка у точки "+p.toShortString()+" защищена. Осмотрите точку A и "
                    +"уточните контур. Без прежнего поручения для новой работы нужна свободная земля");
        return cells;
    }

    private static FieldAccess access(Context c,UUID farmer,List<BlockPos> beds) {
        var person=c.town().independent(farmer);
        if (person==null) return null;
        var work=BlockPos.of(person.work());
        var land=Territory.get(c.level());
        for (var p:beds) {
            var field=land.at(p);
            if (field!=null && !field.operator().equals(farmer) || p.above().distManhattan(work)>46) return null;
        }
        return FieldAccess.check(c.level(),new FieldAccess.Plot(LandBook.NONE,c.town().id(),c.actor().getUUID(),
                farmer,c.core().getBlockPos(),work,beds.getFirst(),false),c.actor());
    }

    // Site accepts an inlet on this plane, outside the rectangle and within four steps of one bed.
    private static IrrigationValve valve(Context c,List<BlockPos> beds,BlockPos pos) {
        var l=c.level();
        var land=Territory.get(l);
        if (pos.getY()!=beds.getFirst().getY() || beds.contains(pos)
                || beds.stream().noneMatch(p->p.distManhattan(pos)<=4)
                || !l.isInWorldBounds(pos) || !l.getWorldBorder().isWithinBounds(pos)
                || !land.inside(c.town().id(),pos) || !pos.closerThan(c.core().getBlockPos(),64)) return null;
        var p=land.at(pos);
        if (p!=null && (p.kind()!=Territory.Kind.WATER || p.state()!=Territory.State.ACTIVE
                || !p.town().equals(c.town().id()) || !p.owner().equals(c.actor().getUUID()))) return null;
        var chunk=l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null || !(chunk.getBlockEntities().get(pos) instanceof IrrigationValve v) || v.isRemoved()
                || !chunk.getBlockState(pos).is(Frontier.IRRIGATION_VALVE.get()) || !l.mayInteract(c.actor(),pos)
                || !CourierAccess.permitted(l,c.actor(),new BlockPos[]{pos})) return null;
        var survey=LandSurvey.get(l);
        if (survey.at(pos)!=null || survey.at(pos.below())!=null || survey.at(pos.above())!=null) return null;
        return v;
    }

    private static void choices(Context c,List<BlockPos> beds,CompoundTag out) {
        var farmers=new ListTag();
        for (var person:c.town().settlers()) {
            if (access(c,person.npc(),beds)==null) continue;
            var row=new CompoundTag();
            row.putUUID("Id",person.npc());
            row.putLong("Work",person.work());
            farmers.add(row);
        }
        require(!farmers.isEmpty(),"Нужен заселившийся фермер со своим сундуком на блок выше пашни. Проверьте расстояние и доступ");
        var outlets=BlockPos.betweenClosedStream(beds.getFirst().offset(-4,0,-4),beds.getLast().offset(4,0,4))
                .filter(p->valve(c,beds,p)!=null).mapToLong(BlockPos::asLong).toArray();
        require(outlets.length>0,"Поставьте вентиль вне грядок на высоте пашни, не дальше четырёх шагов от края поля");
        out.put("Farmers",farmers);
        out.putLongArray("Valves",outlets);
    }

    private static LandReview.Site previous(Context c,UUID farmer) {
        var prior=new ArrayList<LandReview.Site>(1);
        Earthworks.visitSites(c.level(),s->{
            if (!farmer.equals(s.farmer())) return;
            require(s.plot().owner().equals(c.actor().getUUID()) && s.plot().town().equals(c.town().id())
                    && s.plot().core().equals(c.core().getBlockPos()),"Проверьте прежний договор фермера");
            prior.add(s);
        });
        return prior.isEmpty()?null:prior.getFirst();
    }

    private static String plan(Context c,Request q,boolean apply) {
        return Earthworks.plan(c.actor(),c.core().getBlockPos(),q.id(),q.first(),q.last(),
                q.choice()/101,q.choice()%101,q.center(),apply);
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.careOffer;
        menu.careOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        long now=c.level().getGameTime();
        if (q.action()==CARE_ASSIGN) require(offer!=null && offer.matches(q,now),CHANGED);
        var beds=beds(c,q);
        out.putLong("First",q.first().asLong());
        out.putLong("Last",q.last().asLong());
        if (q.action()==CARE_LIST) {
            choices(c,beds,out);
            return;
        }
        require(q.action()==CARE_ASSIGN || q.action()==CARE_QUOTE && q.revision()==0,CHANGED);
        require(q.choice()>=0 && q.choice()/101<=q.choice()%101,"Выберите влажность от 0 до 100%");
        var worker=access(c,q.id(),beds);
        require(worker!=null,"Проверьте фермера и рабочий сундук");
        var point=valve(c,beds,q.center());
        require(point!=null,"Проверьте выбранный вентиль и доступ к нему");
        var prior=previous(c,q.id());
        var estimate=plan(c,q,false);
        var l=c.level();
        var land=Territory.get(l);
        var surfaces=new ArrayList<BlockState>();
        for (var bed:beds) for (int dy=-1;dy<=1;dy++) surfaces.add(l.getBlockState(bed.above(dy)));
        surfaces.add(point.getBlockState());
        var terms=new Terms(c.town().id(),c.actor().getUUID(),q.id(),worker.chest().getBlockPos(),q.first(),q.last(),
                q.center(),q.choice(),prior,land.at(q.first()),land.at(q.center()),List.copyOf(surfaces),estimate);
        if (q.action()==CARE_ASSIGN) {
            require(terms.equals(offer.terms) && offer.valve.get()==point && offer.chest.get()==worker.chest()
                    && offer.farmer.get()==worker.npc(),CHANGED);
            plan(c,q,true);
        } else {
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.careOffer=new Offer(nonce,now+1200,terms,new WeakReference<>(worker.npc()),
                    new WeakReference<>(worker.chest()),new WeakReference<>(point));
            out.putLong("Signature",nonce);
            if (prior!=null) out.putLong("Previous",prior.plot().soil().asLong());
        }
        out.putLong("Valve",q.center().asLong());
        out.putLong("Work",worker.chest().getBlockPos().asLong());
        out.putUUID("Farmer",q.id());
        out.putInt("Bounds",q.choice());
        out.putString("Estimate",estimate);
    }
}
