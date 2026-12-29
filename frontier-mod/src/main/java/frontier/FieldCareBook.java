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
                         BlockPos valve,int bounds,List<BlockPos> beds,int outside,LandReview.Site previous,Territory.Parcel field,
                         Territory.Parcel inlet,List<BlockState> surface,String estimate) {}

    record Offer(long nonce,long expires,Terms terms,WeakReference<Mob> farmer,
                 WeakReference<ChestBlockEntity> chest,WeakReference<IrrigationValve> valve) {
        boolean matches(Request q,long now) {
            return q.action()==CARE_ASSIGN && nonce!=0 && q.revision()==nonce && now<expires
                    && terms.first.equals(q.first()) && terms.last.equals(q.last()) && terms.valve.equals(q.center())
                    && terms.bounds==q.choice() && terms.farmer.equals(q.id());
        }
    }

    private record Contour(List<BlockPos> cells,List<BlockPos> beds,FieldLayout.Plan layout) {}
    private record Outlet(BlockPos pos,List<BlockPos> beds) {}

    private static Contour contour(Context c,Request q) {
        var a=q.first();
        var b=q.last();
        require(a.getY()==b.getY() && Math.abs((long)a.getX()-b.getX())<=8 && Math.abs((long)a.getZ()-b.getZ())<=8,
                "Выберите A и B на высоте пашни. Контур до 9×9, в зоне вентиля до 36 грядок");
        var level=c.level();
        var land=Territory.get(level);
        var cells=BlockPos.betweenClosedStream(a,b).map(BlockPos::immutable).toList();
        for (var p:cells) {
            require(level.isInWorldBounds(p) && level.getWorldBorder().isWithinBounds(p) && level.hasChunkAt(p)
                    && land.inside(c.town().id(),p) && p.closerThan(c.core().getBlockPos(),64)
                    && level.mayInteract(c.actor(),p),"Проверьте границы и доступ к полю");
        }
        require(CourierAccess.permitted(level,c.actor(),cells.toArray(BlockPos[]::new)),"Нет доступа к грядкам");
        var layout=FieldLayout.check(c,q);
        // Keep the map's traversal order. Dirt in paths or in a free selection is never authorised.
        var beds=cells.stream().filter(p->layout==null?FieldGround.kind(level.getBlockState(p),"farmland")
                :layout.beds().contains(p)).toList();
        require(!beds.isEmpty(),"В контуре нет пашни TFC. Вспашите землю и выберите высоту грядок");
        return new Contour(cells,beds,layout);
    }

    private static List<BlockPos> covered(Context c,Request q,Contour contour,BlockPos pos,List<LandReview.Site> pending) {
        var cells=LandBook.DRY_FIELD.equals(pos)?contour.beds:contour.beds.stream().filter(p->IrrigationForecast.reaches(pos,p)).toList();
        require(!cells.isEmpty(),"Нужен вентиль в пределах четырёх блоков от пашни");
        require(cells.size()<=WaterPlan.LIMIT,"В зоне вентиля больше 36 грядок. Уменьшите контур A–B");
        var land=Territory.get(c.level());
        for (var p:cells) {
            var parcel=land.at(p);
            require(parcel==null || parcel.kind()==Territory.Kind.FIELD && parcel.state()==Territory.State.ACTIVE
                    && parcel.owner().equals(c.actor().getUUID()) && parcel.town().equals(c.town().id()),
                    "Часть земли занята или готовится к сносу");
        }
        for (var old:pending) if (!java.util.Collections.disjoint(old.beds(),cells)
                || q.action()!=CARE_LIST && q.id().equals(old.farmer())) {
            throw new IllegalArgumentException("Для прежнего поручения нужна сверка. Осмотрите грядку "
                    +old.beds().getFirst().toShortString()+" через «Осмотреть точку A», затем нажмите «Сверить поле»");
        }
        var survey=LandSurvey.get(c.level());
        for (var p:Territory.columns(cells)) if (survey.at(p)!=null)
            throw new IllegalArgumentException("Находка у точки "+p.toShortString()+" защищена. Уточнение контура "
                    +"не снимает защиту грядок. Для нового поля выберите свободное место");
        return cells;
    }

    private static boolean serves(Context c,UUID farmer,BlockPos work,Outlet outlet) {
        if (!LandBook.DRY_FIELD.equals(outlet.pos) && outlet.pos.above().distManhattan(work)>46) return false;
        var land=Territory.get(c.level());
        for (var p:outlet.beds) {
            var field=land.at(p);
            if (field!=null && !field.operator().equals(farmer) || p.above().distManhattan(work)>46) return false;
        }
        return true;
    }

    private static FieldAccess access(Context c,UUID farmer,BlockPos work,BlockPos bed) {
        return FieldAccess.check(c.level(),new FieldAccess.Plot(LandBook.NONE,c.town().id(),c.actor().getUUID(),
                farmer,c.core().getBlockPos(),work,bed,false),c.actor());
    }

    private static IrrigationValve valve(Context c,Contour contour,BlockPos pos) {
        var l=c.level();
        var land=Territory.get(l);
        if (pos.getY()!=contour.cells.getFirst().getY()
                || contour.beds.stream().noneMatch(p->IrrigationForecast.reaches(pos,p))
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

    private static void choices(Context c,Request q,Contour contour,List<LandReview.Site> pending,CompoundTag out,FieldLayout.Plan layout) {
        var options=new ArrayList<Outlet>();
        String refusal="Поставьте вентиль на высоте пашни в пределах четырёх блоков от грядки, в том числе по диагонали";
        var first=contour.cells.getFirst().offset(-4,0,-4);
        var last=contour.cells.getLast().offset(4,0,4);
        for (var p:BlockPos.betweenClosed(first,last)) {
            if (layout!=null && !p.equals(layout.valve()) || valve(c,contour,p)==null) continue;
            try {
                options.add(new Outlet(p.immutable(),covered(c,q,contour,p,pending)));
            } catch (IllegalArgumentException unavailable) {
                refusal=unavailable.getMessage();
            }
        }
        try {
            options.add(new Outlet(LandBook.DRY_FIELD,covered(c,q,contour,LandBook.DRY_FIELD,pending)));
        } catch (IllegalArgumentException unavailable) {
            refusal=unavailable.getMessage();
        }
        if (layout!=null) options.removeIf(o->!o.pos.equals(layout.valve())
                || !layout.matches(o.beds.stream().mapToLong(BlockPos::asLong).toArray()));
        require(!options.isEmpty(),refusal);
        var farmers=new ListTag();
        for (var person:c.town().settlers()) {
            var work=BlockPos.of(person.work());
            if (layout!=null && !layout.serves(work)) continue;
            var usable=options.stream().filter(o->serves(c,person.npc(),work,o)).toList();
            if (usable.isEmpty() || access(c,person.npc(),work,usable.getFirst().beds.getFirst())==null) continue;
            var row=new CompoundTag();
            row.putUUID("Id",person.npc());
            row.putLong("Work",person.work());
            row.putLongArray("Valves",usable.stream().mapToLong(o->o.pos.asLong()).toArray());
            farmers.add(row);
        }
        require(!farmers.isEmpty(),"Нужен заселившийся фермер со своим сундуком на блок выше пашни. Проверьте расстояние и доступ");
        out.put("Farmers",farmers);
    }

    private static LandReview.Site previous(Context c,UUID farmer,List<BlockPos> beds,BlockPos valve) {
        var prior=new ArrayList<LandReview.Site>(1);
        Earthworks.visitSites(c.level(),s->{
            if (!farmer.equals(s.farmer())) return;
            require(s.plot().owner().equals(c.actor().getUUID()) && s.plot().town().equals(c.town().id())
                    && s.plot().core().equals(c.core().getBlockPos()),"Проверьте прежний договор фермера");
            if (valve.equals(s.outlet()) || !java.util.Collections.disjoint(beds,s.beds())) prior.add(s);
        });
        return prior.isEmpty()?null:prior.getFirst();
    }

    private static String plan(Context c,Request q,List<BlockPos> beds,boolean apply) {
        return Earthworks.plan(c.actor(),c.core().getBlockPos(),q.id(),beds,
                FieldLayout.bounds(q.choice())/101,FieldLayout.bounds(q.choice())%101,LandBook.DRY_FIELD.equals(q.center())?null:q.center(),apply,FieldLayout.code(q.choice()));
    }

    static void page(Context c,Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.careOffer;
        menu.careOffer=null;
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        if (q.action()==CARE_STOP) {
            var field=Territory.get(c.level()).at(q.first());
            require(q.first().equals(q.last()) && q.choice()==0 && field!=null && field.kind()==Territory.Kind.FIELD
                    && field.state()==Territory.State.ACTIVE && field.version()==q.revision()
                    && field.owner().equals(c.actor().getUUID()) && field.town().equals(c.town().id()),CHANGED);
            Earthworks.status(c.actor(),menu.corePos(),field.operator(),true,q.first(),q.id());
            out.putUUID("CareOrder",q.id());
            return;
        }
        long now=c.level().getGameTime();
        if (q.action()==CARE_ASSIGN) require(offer!=null && offer.matches(q,now),CHANGED);
        var contour=contour(c,q);
        var layout=contour.layout;
        int bounds=FieldLayout.bounds(q.choice());
        out.putInt("Layout",FieldLayout.code(q.choice()));
        var pending=LandReview.pending(c.actor(),c.core().getBlockPos());
        out.putLong("First",q.first().asLong());
        out.putLong("Last",q.last().asLong());
        if (q.action()==CARE_LIST) {
            choices(c,q,contour,pending,out,layout);
            return;
        }
        require(q.action()==CARE_ASSIGN || q.action()==CARE_QUOTE && q.revision()==0,CHANGED);
        require(q.choice()>=0 && bounds/101<=bounds%101,"Выберите влажность от 0 до 100%");
        boolean dry=LandBook.DRY_FIELD.equals(q.center());
        var point=dry?null:valve(c,contour,q.center());
        require(dry || point!=null,"Проверьте выбранный вентиль и доступ к нему");
        var beds=covered(c,q,contour,q.center(),pending);
        require(layout==null || layout.matches(beds.stream().mapToLong(BlockPos::asLong).toArray()),CHANGED);
        int outside=contour.beds.size()-beds.size();
        var person=c.town().independent(q.id());
        require(person!=null,"Проверьте фермера и рабочий сундук");
        var work=BlockPos.of(person.work());
        require(layout==null || layout.serves(work),"Проверьте расстояние от начала полосы до сундука");
        var worker=access(c,q.id(),work,beds.getFirst());
        require(worker!=null && serves(c,q.id(),work,new Outlet(q.center(),beds)),"Проверьте фермера и рабочий сундук");
        var prior=previous(c,q.id(),beds,q.center());
        var estimate=plan(c,q,beds,false);
        var l=c.level();
        var land=Territory.get(l);
        var surfaces=new ArrayList<BlockState>();
        for (var bed:beds) for (int dy=-1;dy<=1;dy++) surfaces.add(l.getBlockState(bed.above(dy)));
        if (!dry) surfaces.add(point.getBlockState());
        var terms=new Terms(c.town().id(),c.actor().getUUID(),q.id(),worker.chest().getBlockPos(),q.first(),q.last(),
                q.center(),q.choice(),beds,outside,prior,land.at(beds.getFirst()),dry?null:land.at(q.center()),List.copyOf(surfaces),estimate);
        if (q.action()==CARE_ASSIGN) {
            require(terms.equals(offer.terms) && offer.valve.get()==point && offer.chest.get()==worker.chest()
                    && offer.farmer.get()==worker.npc(),CHANGED);
            plan(c,q,beds,true);
        } else {
            long nonce=UUID.randomUUID().getLeastSignificantBits();
            menu.careOffer=new Offer(nonce,now+1200,terms,new WeakReference<>(worker.npc()),
                    new WeakReference<>(worker.chest()),new WeakReference<>(point));
            out.putLong("Signature",nonce);
            if (prior!=null) out.putLong("Previous",prior.plot().soil().asLong());
        }
        out.putLongArray("CareBeds",beds.stream().mapToLong(BlockPos::asLong).toArray());
        out.putInt("Gaps",contour.cells.size()-contour.beds.size());
        out.putInt("Outside",outside);
        out.putLong("Valve",q.center().asLong());
        out.putLong("Work",worker.chest().getBlockPos().asLong());
        out.putUUID("Farmer",q.id());
        out.putInt("Bounds",bounds);
        if (layout!=null) out.putInt("Till",(int)beds.stream().filter(p->FieldGround.tillable(l,p)).count());
        out.putString("Estimate",estimate);
    }
}
