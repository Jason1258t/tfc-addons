package frontier;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;

/**
 * One dimension, one server-thread writer. Boundaries are a union of XZ rectangles.
 * Parcels occupy exact XYZ cells, including otherwise empty access and crop space.
 * Work orders may refer to a parcel but never own its lifetime.
 */
public final class Territory extends SettlementData {
    public static final int FIRST_LIMIT=4096, SECOND_LIMIT=16384, MAX_AREA=65536, MAX_CELLS=16384;
    private static final int MAX_REGIONS=64, MAX_PARCELS=16384, TOTAL_CELLS=524288;
    private final Map<UUID,List<Region>> borders=new LinkedHashMap<>();
    private final Map<UUID,Integer> areas=new HashMap<>();
    private final Map<UUID,Parcel> parcels=new LinkedHashMap<>();
    private final Map<UUID,WarehouseReservation> warehouses=new LinkedHashMap<>();
    private final Map<UUID,WarehouseVisit.Call> inspections=new LinkedHashMap<>();
    private final Map<UUID,WarehouseCertificate> acceptedWarehouses=new LinkedHashMap<>();
    List<WarehouseCertificate> stores(UUID town,UUID owner) {
        mutable();
        return acceptedWarehouses.entrySet().stream().filter(e->{
            var p=parcels.get(e.getKey());
            return p!=null && p.town().equals(town) && p.owner().equals(owner)
                    && p.kind()==Kind.STORAGE && p.state()==State.ACTIVE;
        }).map(Map.Entry::getValue).toList();
    }
    WarehouseCertificate certificate(UUID id) { mutable(); return acceptedWarehouses.get(id); }
    void changeBin(UUID town,UUID owner,UUID id,WarehouseCertificate seen,int index,UUID seal,boolean enabled) {
        var p=parcel(id);
        require(p.owner.equals(owner) && p.town.equals(town) && seen!=null && certificate(id)==seen,
                "Откройте свежий акт своего склада");
        seen.validate(p);
        var next=seen.update(index,seal,enabled);
        acceptedWarehouses.put(id,next);
        changed();
    }

    Collection<WarehouseVisit.Call> inspections() { mutable(); return List.copyOf(inspections.values()); }
    boolean inspecting(UUID worker) { mutable(); return inspections.containsKey(worker); }
    WarehouseVisit.Call visit(UUID id) {
        mutable();
        return inspections.values().stream().filter(c->c.id().equals(id)).findFirst().orElse(null);
    }

    void dispatch(WarehouseVisit.Call call) {
        var title=parcel(call.id());
        var plan=warehouse(title.town,title.owner,call.id());
        require(plan.wood()!=null && visit(call.id())==null && !inspecting(call.worker()),
                "Вызов уже принят или смета отсутствует");
        inspections.put(call.worker(),call);
        changed();
    }

    void recall(WarehouseVisit.Call call) {
        mutable();
        if (inspections.remove(call.worker(),call)) changed();
    }
    private final Map<UUID,TradePost.Layout> yards=new LinkedHashMap<>();
    private final Map<Long,UUID> yardBooks=new HashMap<>();
    private final Map<Long,UUID> occupied=new HashMap<>();
    private final Map<UUID,UUID> orders=new HashMap<>();
    private final ServerLevel level;
    private static final int MAX_SURVEYS=4096;
    private final Map<UUID,SurveyOrder> surveys=new LinkedHashMap<>();
    private final Map<UUID,SurveyOrder> activeSurveys=new LinkedHashMap<>();

    SurveyOrder survey(UUID id) { mutable(); return surveys.get(id); }
    Collection<SurveyOrder> history() { mutable(); return surveys.values(); }
    /** Lifetime gross survey earnings in this dimension, before wallet spending. At most MAX_SURVEYS * 4. */
    public int earnings(UUID town,UUID worker) {
        mutable();
        return surveys.values().stream().filter(j->j.town.equals(town) && j.worker.equals(worker))
                .mapToInt(SurveyOrder::paid).sum();
    }
    Collection<SurveyOrder> outstanding() { mutable(); return activeSurveys.values(); }
    boolean holds(UUID town) { mutable(); return activeSurveys.containsKey(town); }
    void book(SurveyOrder job,int limit) {
        mutable();
        require(surveys.size()<MAX_SURVEYS && !surveys.containsKey(job.id),"Номер освоения уже использован или книга заполнена");
        require(bounded(job.town),"Неизвестная территория");
        if (job.live()) {
            require(previewExpand(job.town,job.low,job.high,limit)-area(job.town)==job.area,"Площадь проекта изменилась");
        }
        if (job.live() || job.kit) {
            require(!holds(job.town) && activeSurveys.values().stream().noneMatch(o->o.worker.equals(job.worker)),
                    "У поселения или землемера есть незавершённое освоение");
            activeSurveys.put(job.town,job);
        }
        surveys.put(job.id,job);
        changed();
    }
    void updated(SurveyOrder job) {
        require(survey(job.id)==job,"Неизвестная заявка");
        if (!job.live() && !job.kit) activeSurveys.remove(job.town,job);
        changed();
    }
    private void checkSurvey(UUID town,Region region,UUID approving) {
        for (var order:activeSurveys.values()) {
            if (!order.live() || order.id.equals(approving)) continue;
            require(!new Region(order.low,order.high).overlaps(region),"Бронь площади другого проекта");
            require(!order.town.equals(town),"Дождитесь завершения предыдущего обследования");
        }
    }

    void expand(UUID town,BlockPos first,BlockPos last,int limit,UUID approving) {
        var order=survey(approving);
        require(order!=null && order.phase==SurveyOrder.Phase.READY && order.town.equals(town)
                && order.low.equals(first) && order.high.equals(last),"Нужна проверенная заявка");
        Region r=new Region(first,last);
        checkSurvey(town,r,approving);
        require(extendedArea(town,r,limit)-area(town)==order.area,"Изменилась площадь");
        addRegion(town,r,limit);
        order.phase=SurveyOrder.Phase.APPROVED;
        order.status="Граница утверждена";
        updated(order);
    }

    public enum Kind {
        FIELD("поле"), WATER("водозабор"), STORAGE("склад"), ROAD("дорога"),
        BUILDING("постройка"), PRIVATE("личный участок"), UNKNOWN("неопознанный объект");
        public final String label;
        Kind(String label) { this.label=label; }
    }
    public enum State { RESERVED, ACTIVE, CLEARING }
    public record Parcel(UUID id, UUID town, UUID owner, UUID operator, Kind kind, Set<BlockPos> cells,
                         long version, State state, UUID delegate, UUID order, UUID signer) {
        public Parcel {
            Objects.requireNonNull(id);
            Objects.requireNonNull(town);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(operator);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(state);
            cells=Set.copyOf(cells);
            require(!cells.isEmpty() && cells.size()<=MAX_CELLS && version>0, "Некорректный участок");
            require((order!=null)==(state==State.CLEARING) && (signer!=null)==(order!=null)
                    && (order==null || kind==Kind.FIELD), "Некорректный указ");
        }
        Parcel change(State next,UUID proxy,UUID decree,UUID actor) {
            return new Parcel(id,town,owner,operator,kind,cells,Math.incrementExact(version),next,proxy,decree,actor);
        }
        boolean authorized(UUID actor) { return owner.equals(actor) || actor.equals(delegate); }
    }

    private record Region(int x1,int z1,int x2,int z2) {
        Region {
            require(x1<=x2 && z1<=z2 && x1>=-30000000 && x2<30000000 && z1>=-30000000 && z2<30000000
                    && (1L+x2-x1)*(1L+z2-z1)<=MAX_AREA,"Слишком большая территория");
        }
        Region(BlockPos a,BlockPos b) {
            this(Math.min(a.getX(),b.getX()),Math.min(a.getZ(),b.getZ()),
                    Math.max(a.getX(),b.getX()),Math.max(a.getZ(),b.getZ()));
        }
        boolean has(int x,int z) { return x>=x1 && x<=x2 && z>=z1 && z<=z2; }
        boolean overlaps(Region r) { return x1<=r.x2 && r.x1<=x2 && z1<=r.z2 && r.z1<=z2; }
    }

    Territory(ServerLevel level) { this.level=level; }

    public static Territory get(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Нужен серверный поток");
        return get(level,"frontier_territory",()->new Territory(level),(tag,lookup)->load(level,tag));
    }

    static void require(boolean valid,String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    public boolean bounded(UUID town) { mutable(); return borders.containsKey(town); }
    public int area(UUID town) { mutable(); return areas.getOrDefault(town,0); }
    public boolean inside(UUID town,BlockPos pos) {
        mutable();
        return within(town,pos.getX(),pos.getZ());
    }
    boolean marketAllowed(UUID town,BlockPos p) {
        mutable();
        if (at(p)!=null) return false;
        if (town!=null && bounded(town)) return inside(town,p);
        if (townAt(p)!=null) return false;
        for (var j:activeSurveys.values()) if (j.live() && new Region(j.low,j.high).has(p.getX(),p.getZ())) return false;
        return true;
    }
    UUID townAt(BlockPos pos) {
        mutable();
        for (var town:borders.keySet()) if (within(town,pos.getX(),pos.getZ())) return town;
        return null;
    }
    private boolean within(UUID town,int x,int z) {
        for (var r:borders.getOrDefault(town,List.of())) if (r.has(x,z)) return true;
        return false;
    }

    private int extendedArea(UUID town,Region r,int limit) {
        Objects.requireNonNull(town);
        int size=area(town);
        require(limit>0 && limit<=MAX_AREA && size<limit,"Исчерпана доступная площадь");
        require(bounded(town) || borders.size()<SettlementRoster.MAX_TOWNS,"Слишком много поселений");
        require(borders.getOrDefault(town,List.of()).size()<MAX_REGIONS,"Слишком много контуров");
        for (var entry:borders.entrySet())
            if (!town.equals(entry.getKey()))
                for (var other:entry.getValue())
                    require(!other.overlaps(r),"Пересечение с владением "+entry.getKey());
        int next=size;
        for (int x=r.x1;x<=r.x2;x++) for (int z=r.z1;z<=r.z2;z++)
            if (!within(town,x,z)) require(++next<=limit,"Недостаточно доступной площади");
        require(next>size,"Контур уже входит во владения");
        return next;
    }

    int previewFirst(UUID town,BlockPos first,BlockPos last) {
        require(!bounded(town),"Первая граница уже утверждена");
        var r=new Region(first,last);
        checkSurvey(town,r,null);
        return extendedArea(town,r,FIRST_LIMIT);
    }
    public void found(UUID town,BlockPos first,BlockPos last) {
        found(town,first,last,null);
    }

    Parcel preparePost(UUID town,UUID owner,TradePost.Layout plan) {
        mutable();
        var cells=LandFoundation.footprint(plan);
        capacity(1,cells.size());
        return fresh(town,owner,owner,Kind.BUILDING,cells,State.RESERVED);
    }

    void found(UUID town,BlockPos first,BlockPos last,Parcel post) {
        require(!bounded(town),"Первая граница уже утверждена");
        if (post!=null) {
            var region=new Region(first,last);
            require(post.town.equals(town) && post.state==State.RESERVED && post.kind==Kind.BUILDING
                    && post.cells.stream().allMatch(p->region.has(p.getX(),p.getZ()) && at(p)==null),
                    "Пост выходит за разрешённую площадку");
            capacity(1,post.cells.size());
        }
        checkSurvey(town,new Region(first,last),null);
        addRegion(town,new Region(first,last),FIRST_LIMIT);
        if (post!=null) insert(post);
    }

    void completePost(UUID owner,TradePost.Layout plan) {
        if (quarantined()) return;
        var p=at(plan.at(2,1,1));
        if (p==null || p.state!=State.RESERVED || p.kind!=Kind.BUILDING || !p.owner.equals(owner)
                || !p.cells.equals(LandFoundation.footprint(plan))) return;
        insert(p.change(State.ACTIVE,null,null,null));
    }
    public int previewExpand(UUID town,BlockPos first,BlockPos last,int limit) {
        require(bounded(town),"Сначала утвердите первую границу");
        checkSurvey(town,new Region(first,last),null);
        return extendedArea(town,new Region(first,last),limit);
    }
    /** Called only after the external survey, consent and financing checks have passed. */
    public void expand(UUID town,BlockPos first,BlockPos last,int limit) {
        require(bounded(town),"Сначала утвердите первую границу");
        require(level==null,"Нужен оплаченный выезд землемера");
        checkSurvey(town,new Region(first,last),null);
        addRegion(town,new Region(first,last),limit);
    }
    public void expand(UUID town,BlockPos first,BlockPos last) {
        expand(town,first,last,FIRST_LIMIT);
    }
    private void addRegion(UUID town,Region r,int limit) {
        int next=extendedArea(town,r,limit);
        borders.computeIfAbsent(town,key->new ArrayList<>()).add(r);
        areas.put(town,next);
        changed();
    }

    public Parcel at(BlockPos pos) { mutable(); return parcels.get(occupied.get(pos.asLong())); }
    public Parcel parcel(UUID id) {
        mutable();
        var p=parcels.get(id);
        require(p!=null,"Участок не найден");
        return p;
    }
    Parcel order(UUID id) {
        mutable();
        var p=parcel(orders.get(id));
        require(id.equals(p.order),"Нужен действующий указ");
        return p;
    }

    private static Set<BlockPos> volume(Collection<BlockPos> source) {
        require(!source.isEmpty() && source.size()<=MAX_CELLS,"Недопустимый объём объекта");
        var cells=new LinkedHashSet<BlockPos>();
        for (var pos:source) {
            require(BlockPos.of(pos.asLong()).equals(pos),"Координаты вне мира");
            cells.add(pos.immutable());
        }
        return cells;
    }

    /** Preview and commit use the same spatial check. Ignore only the object's own existing cells. */
    private void check(UUID town,Collection<BlockPos> cells,UUID existing) {
        check(town,cells,existing,null);
    }

    private void check(UUID town,Collection<BlockPos> cells,UUID existing,LandReview review) {
        check(town,cells,existing,review,null);
    }

    private void check(UUID town,Collection<BlockPos> cells,UUID existing,LandReview review,YardLand.Permit yard) {
        mutable();
        var errors=new ArrayList<String>();
        for (var pos:cells) {
            if (!inside(town,pos)) errors.add(pos.toShortString()+" вне границы");
            if (level!=null && (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || !level.hasChunkAt(pos))) errors.add(pos.toShortString()+" недоступно");
            var p=at(pos);
            if (p!=null && !p.id.equals(existing))
                errors.add(pos.toShortString()+" "+p.kind.label+" "+p.id+" владелец "+p.owner);
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException("Занята или недоступна земля: "+String.join(" · ",errors));
        if (level!=null) TerritoryGuard.check(level,cells,existing==null?null:parcel(existing),review,yard);
    }

    private void capacity(int count,int cells) {
        require(parcels.size()+count<=MAX_PARCELS && occupied.size()+cells<=TOTAL_CELLS,"Карта участков заполнена");
    }
    private Parcel fresh(UUID town,UUID owner,UUID operator,Kind kind,Set<BlockPos> cells,State state) {
        return new Parcel(UUID.randomUUID(),town,owner,operator,kind,cells,1,state,null,null,null);
    }
    private void insert(Parcel p) {
        parcels.put(p.id,p);
        for (var pos:p.cells) occupied.put(pos.asLong(),p.id);
        if (p.order!=null) orders.put(p.order,p.id);
        changed();
    }

    /** A project reserves every planned cell, including foundation, loading bay and clearances. */
    public UUID reserve(UUID town,UUID owner,Kind kind,Collection<BlockPos> positions) {
        var cells=volume(positions);
        check(town,cells,null);
        capacity(1,cells.size());
        var p=fresh(town,owner,owner,kind,cells,State.RESERVED);
        insert(p);
        return p.id;
    }

    UUID yard(BlockPos book) { mutable(); return yardBooks.get(book.asLong()); }
    TradePost.Layout yardLayout(UUID id) { mutable(); return yards.get(id); }

    private void indexYard(Parcel parcel,TradePost.Layout layout) {
        require(layout.front().getAxis()!=Direction.Axis.Y && parcel.state==State.ACTIVE
                && parcel.kind==Kind.BUILDING && parcel.owner.equals(parcel.operator)
                && parcel.delegate==null && parcel.version==1 && yards.size()<SettlementRoster.MAX_TOWNS
                && parcel.cells.equals(Set.copyOf(YardInspection.extension(layout))),
                "Неверная разметка торгового двора");
        long book=layout.at(2,1,1).asLong();
        require(!yardBooks.containsKey(book) && yards.keySet().stream().noneMatch(id->parcels.get(id).town.equals(parcel.town)),
                "Двор уже зарегистрирован");
        yardBooks.put(book,parcel.id);
        yards.put(parcel.id,layout);
    }

    UUID registerYard(YardLand.Permit permit) {
        var cells=volume(YardInspection.extension(permit.layout));
        check(permit.town,cells,null,null,permit);
        capacity(1,cells.size());
        var p=fresh(permit.town,permit.owner,permit.owner,Kind.BUILDING,cells,State.ACTIVE);
        indexYard(p,permit.layout);
        insert(p);
        return p.id;
    }

    // The title, signed job and completion stay on the same parcel, including its access road.
    private final Map<UUID,HomePlan> homes=new LinkedHashMap<>();
    private final Map<UUID,HomeBuild.Order> homeOrders=new LinkedHashMap<>();

    public HomePlan home(UUID id) { mutable(); return homes.get(id); }
    public Map<UUID,HomePlan> homes(UUID town,UUID owner) {
        mutable();
        var result=new LinkedHashMap<UUID,HomePlan>();
        homes.forEach((id,plan)->{
            var p=parcel(id);
            if (p.town.equals(town) && p.owner.equals(owner)) result.put(id,plan);
        });
        return java.util.Collections.unmodifiableMap(result);
    }

    UUID reserveHome(UUID town,UUID owner,HomePlan plan) {
        var cells=plan.layout().stream().map(WarehousePlan.Cell::pos).toList();
        var id=reserve(town,owner,Kind.BUILDING,cells);
        homes.put(id,plan);
        return id;
    }

    HomeBuild.Order homeOrder(UUID id) { mutable(); return homeOrders.get(id); }
    Map<UUID,HomeBuild.Order> homeOrders() { mutable(); return Map.copyOf(homeOrders); }

    void homeOrder(UUID id,HomeBuild.Order o) {
        var p=parcel(id);
        var plan=home(id);
        require(plan!=null && !homeOrders.containsKey(id) && o.id().equals(id)
                && o.town.equals(p.town) && o.owner.equals(p.owner)
                && o.complete()==(p.state==State.ACTIVE)
                && o.total==plan.bill().values().stream().mapToInt(Integer::intValue).sum(),
                "Подпись или смета дома расходится с участком");
        checkHomeCrew(o);
        var remaining=new HashMap<>(plan.bill());
        for (var trip:o.supply.trips())
            require(remaining.merge(trip.item(),-trip.count(),Integer::sum)>=0,
                    "Поставка превышает смету дома · "+trip.item());
        homeOrders.put(id,o);
        changed();
    }

    void checkHomeCrew(HomeBuild.Order o) {
        require(o.complete() || homeOrders.values().stream().noneMatch(r->!r.complete() && !r.id().equals(o.id())
                && (r.worker().equals(o.worker()) || r.chest.equals(o.chest)
                || r.call.job().equals(o.call.job()) || r.origin.job().equals(o.call.job())
                || r.call.job().equals(o.origin.job()) || r.origin.job().equals(o.origin.job()))),
                "Строитель, вакансия или рабочий сундук уже заняты на другом доме");
    }

    /** Replace a checked assignment without ever dropping its reservation or allowing a second signer. */
    void replaceHomeOrder(HomeBuild.Order old,HomeBuild.Order next) {
        require(homeOrder(old.id())==old && !old.complete() && !old.waiting() && !old.installing
                && !next.complete() && !next.installing && next.revision>0 && next.revision==old.revision+1
                && old.id().equals(next.id()) && old.town.equals(next.town) && old.owner.equals(next.owner)
                && old.core.equals(next.core) && old.chest.equals(next.chest) && old.origin.save().equals(next.origin.save())
                && old.total==next.total && old.done==next.done && old.shipped==next.shipped && old.supply.equals(next.supply)
                && (old.worker().equals(next.worker()) ? old.paused!=next.paused && old.call.save().equals(next.call.save())
                        : !next.paused && old.call.start()<=next.call.start()),"Обновите поручение строителя");
        checkHomeCrew(next);
        homeOrders.put(next.id(),next);
        changed();
    }

    void cancelHome(UUID id,UUID owner) {
        var p=parcel(id);
        require(home(id)!=null && p.owner.equals(owner) && p.state==State.RESERVED && homeOrder(id)==null,
                "Отменить можно только свою неподписанную бронь дома");
        check(p.town,p.cells,id);
        homes.remove(id);
        remove(p);
    }

    /** The deed covers the entire reserved drawing. No field order, block or inventory is consumed. */
    void releaseHome(HomeBuild.Order order,UUID actor,SettlementRoster roster,SettlementRoster.Town town,CourierJob ledger) {
        var p=parcel(order.id());
        var plan=home(p.id);
        require(plan!=null && homeOrder(p.id)==order && p.kind==Kind.BUILDING
                && p.owner.equals(actor) && p.town.equals(town.id()) && town.owner().equals(actor)
                && town.core()==order.core.asLong() && roster.town(p.town)==town
                && p.state==(order.complete()?State.ACTIVE:State.RESERVED)
                && p.cells.stream().allMatch(pos->at(pos)==p && inside(p.town,pos)),
                "Обновите указ и границы дома");
        HomeRelease.stopped(order,ledger);
        boolean registered=HomeRelease.vacant(town,plan);
        // Any required settlement checkpoint must finish before the parcel or chest is touched.
        if (registered) roster.removeHome(town,plan.head().asLong());
        homeOrders.remove(p.id);
        homes.remove(p.id);
        remove(p);
    }

    void acceptHome(UUID id,UUID owner) {
        var p=parcel(id);
        var order=homeOrder(id);
        require(order!=null && !order.complete() && !order.installing && !order.paused && order.done()==order.total
                && p.owner.equals(owner) && p.state==State.RESERVED,"Дом ещё не готов или уже сдан");
        check(p.town,p.cells,id);
        order.complete=true;
        insert(p.change(State.ACTIVE,null,null,null));
    }

    UUID reserveWarehouse(UUID town,UUID actor,WarehouseReservation plan) {
        var cells=WarehousePlan.layout(plan.corner,plan.front).stream().map(WarehousePlan.Cell::pos).toList();
        UUID id=reserve(town,actor,Kind.STORAGE,cells);
        warehouses.put(id,plan);
        return id;
    }

    List<WarehousePlan.Booking> warehouses(UUID town,UUID actor) {
        mutable();
        var out=new ArrayList<WarehousePlan.Booking>();
        warehouses.forEach((id,plan)->{
            var p=parcel(id);
            if (p.town.equals(town) && p.owner.equals(actor)) out.add(plan.view(id));
        });
        return List.copyOf(out);
    }

    WarehouseReservation warehouse(UUID town,UUID actor,UUID id) {
        var p=parcel(id);
        var plan=warehouses.get(id);
        require(plan!=null && p.owner.equals(actor) && p.town.equals(town),"Недоступная бронь склада");
        plan.validate(p);
        return plan;
    }

    void touched(BlockPos pos) {
        if (quarantined() || warehouses.isEmpty()) return;
        var plan=warehouses.get(occupied.get(pos.asLong()));
        if (plan!=null && !plan.started()) {
            plan.touch();
            changed();
        }
    }

    void cancelWarehouse(UUID town,UUID actor,UUID id,List<CompoundTag> now) {
        var plan=warehouse(town,actor,id);
        require(plan.wood()==null,"По этой брони уже подписана смета");
        require(!plan.started(),"Работы уже начаты. Сохранена бронь всей площадки");
        if (!plan.same(now)) {
            touched(plan.corner);
            throw new IllegalArgumentException("Площадка изменилась. Нужна сверка");
        }
        var p=parcel(id);
        check(town,p.cells,id);
        warehouses.remove(id);
        remove(p);
    }

    void signWarehouse(UUID town,UUID actor,UUID id,String wood,List<CompoundTag> now) {
        var plan=warehouse(town,actor,id);
        require(plan.same(now),"Площадка изменилась. Снова осмотрите склад");
        check(town,parcel(id).cells,id);
        plan.sign(wood);
        changed();
    }

    void acceptWarehouse(UUID town,UUID actor,WarehouseVisit.Call call,String wood,WarehouseBuildInspection.Report report) {
        var id=call.id();
        require(visit(id)==call,"Строитель не назначен");
        var plan=warehouse(town,actor,id);
        require(plan.wood()!=null && plan.wood().equals(wood) && report.ready(),"Проверьте сборку навеса");
        var p=parcel(id);
        check(town,p.cells,id);
        var accepted=p.change(State.ACTIVE,null,null,null);
        var certificate=new WarehouseCertificate(plan.corner,plan.front,wood,call.worker(),call.job());
        certificate.validate(accepted);
        if (level!=null) certificate=WarehouseSupply.identify(level,certificate);
        inspections.remove(call.worker());
        warehouses.remove(id);
        acceptedWarehouses.put(id,certificate);
        insert(accepted);
    }

    WarehouseReservation signedWarehouse(Parcel p) {
        var plan=warehouses.get(p.id);
        return plan==null || plan.wood()==null ? null : plan;
    }

    public void activate(UUID id,UUID actor) {
        var p=parcel(id);
        require(!homes.containsKey(id),"Дом принимает строитель");
        require(!warehouses.containsKey(id),"Проект склада требует приёмки строительства");
        require(p.state==State.RESERVED && p.owner.equals(actor),"Нет права принять проект");
        check(p.town,p.cells,id);
        insert(p.change(State.ACTIVE,null,null,null));
    }
    /** Only the project manager may cancel a reservation once it proved no work has begun. */
    void cancelUnstarted(UUID id,UUID actor) {
        var p=parcel(id);
        require(!homes.containsKey(id),"Сначала сверьте площадку дома");
        require(!warehouses.containsKey(id),"Сначала сверьте площадку склада");
        require(p.state==State.RESERVED && p.owner.equals(actor),"Бронь недоступна");
        remove(p);
    }
    private void remove(Parcel p) {
        acceptedWarehouses.remove(p.id);
        parcels.remove(p.id);
        for (var pos:p.cells) occupied.remove(pos.asLong(),p.id);
        if (p.order!=null) orders.remove(p.order,p.id);
        changed();
    }

    public UUID register(UUID town,UUID owner,Kind kind,Collection<BlockPos> positions,boolean apply) {
        var cells=volume(positions);
        check(town,cells,null);
        capacity(1,cells.size());
        if (!apply) return null;
        var p=fresh(town,owner,owner,kind,cells,State.ACTIVE);
        insert(p);
        return p.id;
    }

    static Set<BlockPos> columns(Collection<BlockPos> anchors) {
        require(!anchors.isEmpty() && anchors.size()<=MAX_CELLS/3,"Нужны клетки участка");
        var positions=new ArrayList<BlockPos>();
        for (var p:anchors) {
            positions.add(p.below()); positions.add(p); positions.add(p.above());
        }
        return volume(positions);
    }

    /** Entire pre-territory operation, with its separately titled water, or nothing. */
    UUID reconcile(LandReview review) {
        var proposed=new ArrayList<Parcel>();
        int size=0;
        UUID result=null;
        for (var entry:review.parts().entrySet()) {
            Kind kind=entry.getKey();
            var cells=entry.getValue();
            var operator=kind==Kind.FIELD?review.farmer():review.owner();
            var current=at(cells.iterator().next());
            if (current!=null) {
                require(current.town.equals(review.town()) && current.owner.equals(review.owner())
                        && current.operator.equals(operator) && current.state==State.ACTIVE
                        && current.kind==kind && current.cells.containsAll(cells),"Участок уже имеет другое назначение");
            }
            check(review.town(),cells,current==null?null:current.id,review);
            if (current==null) {
                size+=cells.size();
                current=fresh(review.town(),review.owner(),operator,kind,cells,State.ACTIVE);
                proposed.add(current);
            }
            if (kind!=Kind.WATER) result=current.id;
        }
        require(!proposed.isEmpty(),"Участок уже оформлен");
        capacity(proposed.size(),size);
        proposed.forEach(this::insert);
        return result;
    }
    private Parcel reuse(UUID town,UUID owner,UUID operator,Kind kind,Set<BlockPos> cells) {
        var p=at(cells.iterator().next());
        boolean same=p!=null && p.town.equals(town) && p.kind==kind && p.state==State.ACTIVE
                && p.owner.equals(owner) && p.operator.equals(operator) && p.cells.containsAll(cells);
        check(town,cells,same?p.id:null);
        return same?p:null;
    }

    /** A single existing chest may be opened under a valid contract, but never over another reservation. */
    public UUID chest(UUID town,UUID owner,BlockPos pos,boolean apply) {
        var cells=columns(List.of(pos));
        var storage=reuse(town,owner,owner,Kind.STORAGE,cells);
        if (storage!=null) return storage.id;
        return register(town,owner,Kind.STORAGE,cells,apply);
    }

    /** All requested beds must be free or belong to one active plot. Water has an independent title. */
    public UUID field(UUID town,UUID owner,UUID farmer,Collection<BlockPos> soils,BlockPos outlet,boolean apply) {
        var cells=columns(soils);
        var field=reuse(town,owner,farmer,Kind.FIELD,cells);
        Set<BlockPos> water=outlet==null?Set.of():columns(List.of(outlet));
        require(java.util.Collections.disjoint(water,cells),"Водозабор внутри грядки");
        boolean addWater=outlet!=null && reuse(town,owner,owner,Kind.WATER,water)==null;
        capacity((field==null?1:0)+(addWater?1:0),(field==null?cells.size():0)+(addWater?water.size():0));
        if (apply) {
            if (field==null) {
                field=fresh(town,owner,farmer,Kind.FIELD,cells,State.ACTIVE);
                insert(field);
            }
            if (addWater) insert(fresh(town,owner,owner,Kind.WATER,water,State.ACTIVE));
        }
        return field==null?null:field.id;
    }

    void delegate(UUID id,UUID owner,UUID proxy) {
        var p=parcel(id);
        require(p.kind==Kind.FIELD && owner.equals(p.owner) && !owner.equals(proxy),"Только собственник может назначить представителя");
        require(p.state==State.ACTIVE || p.state==State.CLEARING && proxy==null,"Участок недоступен для делегирования");
        insert(p.change(p.state,proxy,p.order,p.signer));
    }
    UUID begin(UUID id,UUID actor) {
        var p=parcel(id);
        require(p.kind==Kind.FIELD && p.state==State.ACTIVE && p.authorized(actor),"Нет права снести это поле");
        check(p.town,p.cells,p.id);
        var order=UUID.randomUUID();
        insert(p.change(State.CLEARING,p.delegate,order,actor));
        return order;
    }
    void cancel(UUID decree,UUID actor) {
        var p=order(decree);
        require(p.owner.equals(actor) || actor.equals(p.signer) && p.authorized(actor),"Нет права отменить указ");
        orders.remove(decree);
        insert(p.change(State.ACTIVE,p.delegate,null,null));
    }
    /** Caller must verify work ledgers, live world and permissions immediately before this commit. */
    void release(UUID decree,UUID actor) {
        var p=order(decree);
        require(actor.equals(p.signer) && p.authorized(actor),"Подпись указа недействительна");
        check(p.town,p.cells,p.id);
        remove(p);
    }

    @Override CompoundTag encode(CompoundTag root) {
        root.putString("Dimension",dimension());
        var regions=new ListTag();
        borders.forEach((town,list)->{
            for (Region r:list) {
                var tag=new CompoundTag();
                tag.putUUID("Town",town);
                tag.putIntArray("Extent",new int[]{r.x1,r.z1,r.x2,r.z2});
                regions.add(tag);
            }
        });
        var objects=new ListTag();
        for (var p:parcels.values()) {
            var tag=new CompoundTag();
            tag.putUUID("Id",p.id); tag.putUUID("Town",p.town);
            tag.putUUID("Owner",p.owner); tag.putUUID("Operator",p.operator);
            tag.putString("Use",p.kind.name()); tag.putString("State",p.state.name());
            tag.putLong("Version",p.version);
            tag.putLongArray("Cells",p.cells.stream().mapToLong(BlockPos::asLong).sorted().toArray());
            if (homes.containsKey(p.id)) tag.put("Home",homes.get(p.id).save());
            if (homeOrders.containsKey(p.id)) tag.put("HomeOrder",homeOrders.get(p.id).save());
            if (warehouses.containsKey(p.id)) tag.put("Warehouse",warehouses.get(p.id).save());
            if (acceptedWarehouses.containsKey(p.id)) tag.put("Canopy",acceptedWarehouses.get(p.id).save());
            var yard=yards.get(p.id);
            if (yard!=null) {
                var extension=new CompoundTag();
                extension.putInt("Revision",TradePost.REVISION);
                extension.putLong("Anchor",yard.anchor().asLong());
                extension.putString("Front",yard.front().name());
                tag.put("Yard",extension);
            }
            if (p.delegate!=null) tag.putUUID("Delegate",p.delegate);
            if (p.order!=null) {
                tag.putUUID("Order",p.order);
                tag.putUUID("Signer",p.signer);
            }
            objects.add(tag);
        }
        var projects=new ListTag();
        for (var order:surveys.values()) projects.add(order.save());
        root.put("Expeditions",projects);
        root.putInt("ExpeditionFormat",2);
        root.put("Regions",regions);
        root.put("Parcels",objects);
        if (!inspections.isEmpty()) {
            var calls=new ListTag();
            for (var call:inspections.values()) calls.add(call.save());
            root.put("Inspections",calls);
        }
        return root;
    }

    private String dimension() { return level==null?"offline":level.dimension().location().toString(); }
    private static UUID optional(CompoundTag tag,String key) { return tag.contains(key)?tag.getUUID(key):null; }

    static Territory load(ServerLevel level,CompoundTag root) {
        var data=new Territory(level);
        try {
            header(root);
            require(root.contains("Schema",Tag.TAG_INT) && data.dimension().equals(root.getString("Dimension")),"Чужая карта");
            for (var raw:rows(root,"Regions",SettlementRoster.MAX_TOWNS*MAX_REGIONS)) {
                var tag=(CompoundTag)raw;
                var town=tag.getUUID("Town");
                var v=tag.getIntArray("Extent");
                require(v.length==4,"Неполный контур");
                data.addRegion(town,new Region(v[0],v[1],v[2],v[3]),data.bounded(town)?MAX_AREA:FIRST_LIMIT);
            }
            for (var raw:rows(root,"Parcels",MAX_PARCELS)) {
                var tag=(CompoundTag)raw;
                var positions=tag.getLongArray("Cells");
                data.capacity(1,positions.length);
                var set=new LinkedHashSet<BlockPos>();
                for (long pos:positions) require(set.add(BlockPos.of(pos)),"Повтор клетки");
                var p=new Parcel(tag.getUUID("Id"),tag.getUUID("Town"),tag.getUUID("Owner"),tag.getUUID("Operator"),
                        Kind.valueOf(tag.getString("Use")),set,number(tag,"Version"),State.valueOf(tag.getString("State")),
                        optional(tag,"Delegate"),optional(tag,"Order"),optional(tag,"Signer"));
                require(!data.parcels.containsKey(p.id) && !data.orders.containsKey(p.order),"Повтор участка или указа");
                for (var pos:p.cells)
                    require(data.inside(p.town,pos) && data.at(pos)==null,"Конфликт сохранённых земель");
                data.insert(p);
                if (tag.contains("Home")) {
                    require(!tag.contains("Yard") && (p.state==State.RESERVED || tag.contains("HomeOrder")),
                            "Неполный акт дома");
                    data.homes.put(p.id,HomePlan.load(tag.getCompound("Home"),p));
                }
                if (tag.contains("HomeOrder"))
                    data.homeOrder(p.id,HomeBuild.Order.load(tag.getCompound("HomeOrder")));
                if (tag.contains("Warehouse"))
                    data.warehouses.put(p.id,WarehouseReservation.load(tag.getCompound("Warehouse"),p));
                if (tag.contains("Canopy"))
                    data.acceptedWarehouses.put(p.id,WarehouseCertificate.load(tag.getCompound("Canopy"),p));
                if (tag.contains("Yard")) {
                    var yard=tag.getCompound("Yard");
                    require(yard.contains("Revision",Tag.TAG_INT) && yard.getInt("Revision")==TradePost.REVISION,
                            "Неизвестная редакция двора");
                    data.indexYard(p,new TradePost.Layout(BlockPos.of(number(yard,"Anchor")),
                            Direction.valueOf(yard.getString("Front"))));
                }
            }
            if (root.contains("Inspections"))
                for (var raw:rows(root,"Inspections",MAX_PARCELS))
                    data.dispatch(WarehouseVisit.Call.load((CompoundTag)raw));
            if (root.contains("ExpeditionFormat") || root.contains("Expeditions")) {
                int format=root.getInt("ExpeditionFormat");
                require(root.contains("ExpeditionFormat",Tag.TAG_INT) && (format==1 || format==2),
                        "Неподдерживаемая версия проектов освоения");
                for (var raw:rows(root,"Expeditions",MAX_SURVEYS))
                    data.book(SurveyOrder.load((CompoundTag)raw,format),MAX_AREA);
            }
            data.setDirty(false);
        } catch (RuntimeException bad) { data.quarantine(root,bad); }
        return data;
    }
}
