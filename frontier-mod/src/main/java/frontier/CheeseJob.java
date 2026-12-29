package frontier;

import frontier.SettlementService.Context;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static frontier.Territory.require;

/** One signed batch per cheesemaker. The barrel, not the employment clock, processes the milk. */
final class CheeseJob extends SettlementData {
    enum Phase { PICKUP, SEAL, WAIT, FINISH, CLOTH, CURDS, DELIVER, DONE, HELD,
        WHEEL_PICKUP, WHEEL_SEAL, WHEEL_WAIT, WHEEL_DELIVER }
    record Plan(UUID town, UUID owner, BlockPos core, UUID worker, UUID vacancy, BlockPos work,
                BlockPos receiver, int count) {
        Plan {
            work=work.immutable();
            receiver=receiver.immutable();
            core=core.immutable();
            require((count==1 || count==2) && !work.equals(receiver) && work.closerThan(core,64)
                    && receiver.closerThan(core,64), "Нужна дубовая бочка с 2 000 или 4 000 мБ молока у фактории");
        }
    }
    /** A second signature references, but never re-opens, the completed four-curd order. */
    record WheelPlan(Plan origin,CheeseWheelBatch batch) {
        WheelPlan {
            require(origin.count==2 && origin.receiver.equals(batch.source())
                    && !origin.work.equals(batch.receiver()) && batch.receiver().closerThan(origin.core,64),
                    "Для четырёх сгустков нужна отдельная вторая бочка у фактории");
        }
    }
    private static final String WHEEL_MARK="FrontierWheelOrder";
    record Access(Entity npc,ChestBlockEntity source,BlockEntity barrel) {}
    private static final String MARK="FrontierRennetOrder", STEP="FrontierRennetStep";
    private static final int LIMIT=SettlementRoster.MAX_TOWNS*SettlementRoster.MAX_VACANCIES;
    private final Map<UUID,Batch> workers=new LinkedHashMap<>();
    private final HolderLookup.Provider lookup;
    private CheeseJob(HolderLookup.Provider lookup) { this.lookup=lookup; }

    static CheeseJob get(ServerLevel level) {
        return get(level,"frontier_cheese",()->new CheeseJob(level.registryAccess()),CheeseJob::load);
    }

    static boolean occupied(ServerLevel l,BlockPos receiver) {
        var book=get(l);
        return book.quarantined() || MilkRun.occupied(l,receiver) || book.workers.values().stream().anyMatch(b->b.phase!=Phase.DONE
                && (receiver.equals(b.plan.receiver) || b.wheel!=null && receiver.equals(b.wheel.receiver())));
    }

    Batch latest(UUID worker) {
        mutable();
        return workers.get(worker);
    }

    static Batch active(ServerLevel level,UUID worker) {
        var book=get(level);
        var b=book.workers.get(worker);
        return book.quarantined() || b==null || b.phase==Phase.DONE ? null : b;
    }

    record Staff(UUID town,UUID owner,BlockPos core,UUID worker,UUID vacancy,BlockPos work) {}
    static Entity employee(Context c,Staff p) {
        LandFoundation.validate(c);
        var l=c.level();
        var town=c.town();
        var staff=town.resident(p.worker);
        var job=town.vacancy(p.vacancy);
        var payroll=SettlementPayroll.get(l);
        var pay=payroll.account(p.worker);
        require(town.id().equals(p.town) && town.owner().equals(p.owner) && town.core()==p.core.asLong()
                && SettlementService.hiringOpen(c.core()) && staff!=null && staff.missingSince()==-1
                && town.municipal(p.worker,p.vacancy) && job!=null && "cheesemaker".equals(job.role())
                && SettlementService.available(l,job) && job.work()==p.work.asLong() && job.workBlock().equals("minecraft:chest")
                && !payroll.quarantined() && !payroll.held(town.core()) && pay!=null && pay.core()==town.core()
                && pay.status()==SettlementPayroll.Status.OPEN && pay.reason()==SettlementPayroll.Reason.NONE,
                "Проверьте наём, жильё и оплату сыровара");
        var employee=EasyNpcBridge.find(p.worker,l);
        require(employee.ok() && employee.handle()!=null && EasyNpcBridge.owned(
                SettlementService.identity(l,town,p.worker),l,employee.handle()),"Сыровар недоступен");
        var npc=EasyNpcBridge.entity(employee.handle());
        require(npc!=null && npc.isAlive() && npc==l.getEntity(p.worker) && npc.blockPosition().closerThan(p.core,64)
                && l.getWorldBorder().isWithinBounds(npc.blockPosition()) && l.mayInteract(c.actor(),npc.blockPosition()),
                "Сыровар вне досягаемости");
        return npc;
    }

    static Access access(Context c,Plan p) {
        var npc=employee(c,new Staff(p.town,p.owner,p.core,p.worker,p.vacancy,p.work));
        var l=c.level();
        var chest=DairyAccess.station(c,p.work);
        require(DairyAccess.receiver(c,p.receiver) && !DairyJob.occupied(l,p.receiver)
                && DairyAccess.permissions(l,c.actor(),npc,null,p.work,p.receiver),"Бочка занята или закрыта для сыровара");
        return new Access(npc,chest,l.getBlockEntity(p.receiver));
    }

    static boolean cloth(ItemStack stack,int needed) {
        return !stack.isEmpty() && stack.getCount()>=needed && stack.getCount()<=stack.getMaxStackSize()
                && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("firmalife:cheesecloth")
                && stack.getComponentsPatch().isEmpty();
    }

    static Plan quote(Context c,UUID worker,BlockPos receiver) {
        var l=c.level();
        var book=get(l);
        book.mutable();
        var town=c.town();
        var person=town.resident(worker);
        require(person!=null && town.vacancy(person.vacancy())!=null,"Выберите нанятого сыровара");
        var work=BlockPos.of(town.vacancy(person.vacancy()).work());
        require(!CellarJob.busy(l,worker) && !MilkRun.busy(l,worker) && active(l,worker)==null && !occupied(l,receiver),"Сыровар или бочка уже заняты");
        require(DairyAccess.receiver(c,receiver),"Выберите доступную дубовую бочку в поселении");
        var p=new Plan(town.id(),town.owner(),BlockPos.of(town.core()),worker,person.vacancy(),work,
                receiver,CheeseBarrel.required(l,receiver));
        var a=access(c,p);
        require(CheeseBarrel.ready(l,receiver,a.source.getItem(0)),
                "В первую ячейку сыровара положите сычуг × "+p.count+". Проверьте рецепт и бочку");
        require(cloth(a.source.getItem(1),2*p.count),"Для второй выдержки положите сырную ткань × "+2*p.count+" во вторую ячейку");
        require(a.source.getItem(2).isEmpty(),"Освободите третью ячейку под сгустки");
        return p;
    }

    static Batch assign(Context c,Plan p) {
        require(p.equals(quote(c,p.worker,p.receiver)),"Состав партии изменился");
        var book=get(c.level());
        var a=access(c,p);
        book.workers.values().removeIf(b->b.phase==Phase.DONE && c.roster().townOf(b.plan.worker)==null);
        require(book.workers.size()<LIMIT || book.workers.containsKey(p.worker),"Журнал сыроварни заполнен");
        var b=book.new Batch(UUID.randomUUID(),p,Phase.HELD);
        b.withCloth=true;
        book.workers.put(p.worker,b);
        book.setDirty();
        b.mark(a.source,Phase.PICKUP);
        stamp(a.barrel,MARK,b.id);
        b.phase=Phase.PICKUP;
        return b;
    }

    static void stamp(BlockEntity barrel,String key,UUID order) {
        var tag=SownStrip.marker(barrel);
        tag.putUUID(key,order);
        barrel.setComponents(DataComponentMap.builder().addAll(barrel.components())
                .set(DataComponents.CUSTOM_DATA,CustomData.of(tag)).build());
        barrel.setChanged();
    }

    private static boolean marked(CompoundTag tag,String key,UUID order) {
        return tag.hasUUID(key) && order.equals(tag.getUUID(key));
    }

    private static boolean accessible(Context c,Access a,BlockPos receiver) {
        return DairyAccess.receiver(c,receiver) && !DairyJob.occupied(c.level(),receiver)
                && DairyAccess.permissions(c.level(),c.actor(),a.npc,null,receiver);
    }

    static WheelPlan quoteWheel(Context c,UUID worker,BlockPos receiver) {
        var l=c.level();
        var last=get(l).latest(worker);
        require(!CellarJob.busy(l,worker) && !MilkRun.busy(l,worker) && last!=null && last.phase==Phase.DONE && last.wheel==null && last.withCloth
                && last.plan.count==2 && last.created>=0 && !last.spoiled,
                "Нужна завершённая партия из четырёх свежих сгустков этого сыровара");
        var p=last.plan;
        var a=access(c,p);
        require(!p.receiver.equals(receiver) && !occupied(l,p.receiver) && !occupied(l,receiver)
                && accessible(c,a,receiver),"Выберите вторую свободную дубовую бочку, доступную сыровару");
        var chest=a.source.getPersistentData();
        require(marked(chest,MARK,last.id) && Phase.DONE.name().equals(chest.getString(STEP))
                && marked(SownStrip.marker(a.barrel),MARK,last.id) && CheeseCurd.collected(l,p.receiver,last.id),
                "Сверьте рабочий сундук и первую бочку с 4 000 мБ сыворотки");
        require(a.source.getItem(3).isEmpty(),"Освободите четвёртую ячейку под головку гауды");
        int water=CheeseWheelBatch.saltWater(l,receiver);
        require(water!=0,"Во второй бочке оставьте только 750 или 1 000 мБ солёной воды");
        var batch=new CheeseWheelBatch(last.id,p.receiver,receiver,water,last.created);
        var stock=a.source.getItem(2);
        require(stock.getCount()==4 && batch.ready(l,stock),
                "Проверьте четыре сгустка из последней партии в третьей ячейке. Свежести должно хватить на выдержку");
        return new WheelPlan(p,batch);
    }

    static Batch assignWheel(Context c,WheelPlan expected) {
        var l=c.level();
        var p=expected.origin;
        var receiver=expected.batch.receiver();
        require(expected.equals(quoteWheel(c,p.worker,receiver)),"Условия формовки изменились. Осмотрите сыроварню заново");
        var book=get(l);
        var a=access(c,p);
        var b=book.new Batch(UUID.randomUUID(),p,Phase.HELD);
        b.wheel=expected.batch;
        b.created=b.wheel.created();
        b.withCloth=true;
        book.workers.put(p.worker,b);
        book.setDirty();
        b.mark(a.source,Phase.WHEEL_PICKUP);
        stamp(l.getBlockEntity(receiver),WHEEL_MARK,b.id);
        b.phase=Phase.WHEEL_PICKUP;
        return b;
    }

    final class Batch {
        final UUID id;
        final Plan plan;
        private Phase phase;
        private CheeseWheelBatch wheel;
        CheeseWheelBatch wheel() { return wheel; }
        private boolean withCloth,spoiled;
        private long created=CourierFood.NONE;
        private ItemStack cargo=ItemStack.EMPTY;
        private Batch(UUID id,Plan plan,Phase phase) {
            require(!LandBook.NONE.equals(id),"Нужен номер партии");
            this.id=id;
            this.plan=plan;
            this.phase=phase;
        }
        Phase phase() { return phase; }
        boolean delivered(Staff s,ChestBlockEntity source) {
            var tag=source.getPersistentData();
            return phase==Phase.DONE && wheel!=null && plan.owner.equals(s.owner) && plan.town.equals(s.town)
                    && plan.core.equals(s.core) && plan.worker.equals(s.worker) && plan.vacancy.equals(s.vacancy)
                    && plan.work.equals(s.work) && source.getBlockPos().equals(s.work)
                    && marked(tag,MARK,id) && Phase.DONE.name().equals(tag.getString(STEP));
        }
        private String wheelStatus(Context c) {
            String second=wheel.receiver().toShortString();
            if (phase==Phase.HELD) return "Сверьте расход сгустков и обе бочки. Повтор формовки остановлен";
            if (phase==Phase.DONE) return "Головка гауды доставлена в четвёртую ячейку. На формовку ушли три сгустка из четырёх. "
                    +"В первой бочке осталось 4 000 мБ сыворотки, во второй "+(wheel.saltWater()-750)+" мБ солёной воды";
            try {
                var chest=DairyAccess.station(c,plan.work);
                if (!chest.getItem(3).isEmpty()) return "Освободите четвёртую ячейку под головку гауды";
                if (phase==Phase.WHEEL_PICKUP && chest.getItem(2).getCount()!=4)
                    return "Верните четыре сгустка последней партии в третью ячейку";
            } catch (IllegalStateException|IllegalArgumentException denied) {return "Проверьте рабочий сундук сыровара";}
            var l=c.level();
            if (resolve(l)==null) return "Сверьте доступ к обеим бочкам, сыворотку и партию сгустков. Проверьте срок свежести";
            return switch (phase) {
                case WHEEL_PICKUP -> "Сыровар возьмёт три сгустка из третьей ячейки в рабочее время";
                case WHEEL_SEAL -> "Сыровар несёт три сгустка к бочке "+second;
                case WHEEL_WAIT -> switch (wheel.stage(l)) {
                    case WAITING -> "Гауда выдерживается в бочке "+second;
                    case DONE -> "Гауда готова. Сыровар заберёт головку в рабочее время";
                    default -> "Проверьте бочку "+second+" и срок свежести сгустков";
                };
                case WHEEL_DELIVER -> "Сыровар несёт головку гауды к рабочему сундуку";
                default -> "Сверьте поручение на формовку";
            };
        }

        String status(Context c) {
            if (wheel!=null) return wheelStatus(c);
            var point=plan.receiver.toShortString();
            if (phase==Phase.HELD) return "Сверьте расход и содержимое бочки "+point+". Повтор остановлен";
            if (phase==Phase.DONE && spoiled) return "Сгустки испортились при перевозке. Уберите их из третьей ячейки";
            if (phase==Phase.DONE && withCloth) return "Доставлено сгустков в третью ячейку × "+2*plan.count
                    +". В бочке "+point+" осталось "+2000*plan.count+" мБ сыворотки";
            if (phase==Phase.DONE) return "Свёрнутое молоко в бочке "+point+" · "+2000*plan.count+" мБ";
            if (phase==Phase.FINISH || phase==Phase.CURDS || phase==Phase.DELIVER) {
                try {
                    var chest=DairyAccess.station(c,plan.work);
                    if (!chest.getItem(2).isEmpty()) return "Освободите третью ячейку для сгустков";
                    if (phase==Phase.FINISH && !cloth(chest.getItem(1),2*plan.count))
                        return "Верните сырную ткань × "+2*plan.count+" во вторую ячейку";
                } catch (IllegalStateException|IllegalArgumentException denied) {return "Проверьте рабочий сундук сыровара";}
            }
            if (resolve(c.level())==null) return "Проверьте доступ, расходники и метки партии у бочки "+point;
            if (phase==Phase.WAIT) return switch (CheeseBarrel.stage(c.level(),plan.receiver,id)) {
                case WAITING -> "Свёртывание в бочке "+point+". Дождитесь окончания выдержки";
                case DONE -> "Свёртывание завершено. Сыровар проверит бочку "+point+" в рабочее время";
                default -> "Сверьте запечатанную бочку "+point+" и состав партии";
            };
            return switch (phase) {
                case PICKUP -> "Сыровар возьмёт сычуг × "+plan.count+" в рабочее время";
                case SEAL -> "Сыровар несёт сычуг к бочке "+point;
                case FINISH -> "Свёртывание завершено. Сыровар идёт за тканью";
                case CLOTH -> "Сыровар несёт ткань к бочке "+point;
                case CURDS -> switch (CheeseCurd.stage(c.level(),plan.receiver,id)) {
                    case WAITING -> "Вторая выдержка в бочке "+point;
                    case DONE -> "Сгустки готовы. Сыровар заберёт их в рабочее время";
                    default -> "Проверьте свежесть сгустков и состояние бочки "+point;
                };
                case DELIVER -> "Сыровар несёт сгустки к рабочему сундуку";
                default -> "Проверьте сыроварню";
            };
        }
        ItemStack cargo() { return cargo.copy(); }

        private void mark(ChestBlockEntity chest,Phase next) {
            var tag=chest.getPersistentData();
            tag.putUUID(MARK,id);
            tag.putString(STEP,next.name());
            chest.setChanged();
        }

        private boolean wheelReady(Context c,Access a) {
            var l=c.level();
            var receiver=wheel.receiver();
            if (!accessible(c,a,receiver) || !marked(SownStrip.marker(l.getBlockEntity(receiver)),WHEEL_MARK,id)
                    || !a.source.getItem(3).isEmpty()) return false;
            var stock=a.source.getItem(2);
            return switch (phase) {
                case WHEEL_PICKUP -> stock.getCount()==4 && wheel.ready(l,stock);
                case WHEEL_SEAL -> stock.getCount()==1 && cargo.getCount()==3 && stock.is(cargo.getItem())
                        && wheel.ready(l,cargo)
                        && KitchenReadiness.detached(l,stock).save(l.registryAccess()).equals(
                        KitchenReadiness.detached(l,cargo).copyWithCount(1).save(l.registryAccess()));
                case WHEEL_WAIT -> wheel.spent(l);
                case WHEEL_DELIVER -> wheel.spent(l) && wheel.collected(l) && head(cargo);
                default -> false;
            };
        }

        private Access resolve(ServerLevel l) {
            if (phase==Phase.HELD || phase==Phase.DONE || active(l,plan.worker)!=this) return null;
            var owner=l.players().stream().filter(a->a.getUUID().equals(plan.owner)).findFirst().orElse(null);
            if (owner==null) return null;
            Access a;
            try {
                var c=LandFoundation.context(owner,plan.core);
                a=access(c,plan);
                var chest=a.source.getPersistentData();
                if (!marked(chest,MARK,id) || !phase.name().equals(chest.getString(STEP))
                        || !marked(SownStrip.marker(a.barrel),MARK,wheel==null?id:wheel.order())) return null;
                if (wheel!=null) return wheelReady(c,a)?a:null;
            } catch (IllegalArgumentException | IllegalStateException unavailable) { return null; }
            if (phase==Phase.WAIT) return a;
            if (phase==Phase.DELIVER) return a.source.getItem(2).isEmpty()
                    && CheeseCurd.collected(l,plan.receiver,id) ? a : null;
            if (phase==Phase.CURDS) return a.source.getItem(2).isEmpty() ? a : null;
            if (phase==Phase.FINISH || phase==Phase.CLOTH)
                return a.source.getItem(2).isEmpty() && CheeseCurd.required(l,plan.receiver,id)==2*plan.count
                        && CheeseCurd.ready(l,plan.receiver,id,phase==Phase.FINISH?a.source.getItem(1):cargo) ? a : null;
            if (phase==Phase.PICKUP && withCloth && (!cloth(a.source.getItem(1),2*plan.count)
                    || !a.source.getItem(2).isEmpty())) return null;
            if (CheeseBarrel.required(l,plan.receiver)!=plan.count || !CheeseBarrel.ready(l,plan.receiver,
                    phase==Phase.PICKUP?a.source.getItem(0):cargo)) return null;
            return a;
        }

        private BlockPos focus() {
            if (wheel!=null) return phase==Phase.WHEEL_PICKUP || phase==Phase.WHEEL_DELIVER ? plan.work : wheel.receiver();
            return phase==Phase.PICKUP || phase==Phase.FINISH || phase==Phase.DELIVER ? plan.work : plan.receiver;
        }

        BlockPos target(ServerLevel l) {
            if (resolve(l)==null) return null;
            if (phase==Phase.WAIT && CheeseBarrel.stage(l,plan.receiver,id)!=CheeseBarrel.Stage.DONE) return null;
            if (phase==Phase.CURDS && CheeseCurd.stage(l,plan.receiver,id)!=CheeseBarrel.Stage.DONE) return null;
            if (phase==Phase.WHEEL_WAIT && wheel.stage(l)!=CheeseBarrel.Stage.DONE) return null;
            return focus();
        }

        boolean arrive(ServerLevel l,BlockPos pos) {
            var a=resolve(l);
            if (a==null || !pos.equals(focus())) return false;
            var point=Vec3.atCenterOf(pos);
            if (a.npc.distanceToSqr(point)>9) return false;
            var hit=l.clip(new ClipContext(a.npc.getEyePosition(),point,ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,a.npc));
            if (hit.getType()!=HitResult.Type.MISS && !pos.equals(hit.getBlockPos())) return false;
            var previous=phase;
            if (previous==Phase.WAIT && CheeseBarrel.stage(l,pos,id)!=CheeseBarrel.Stage.DONE) return false;
            if (previous==Phase.CURDS && CheeseCurd.stage(l,pos,id)!=CheeseBarrel.Stage.DONE) return false;
            if (previous==Phase.WHEEL_WAIT && wheel.stage(l)!=CheeseBarrel.Stage.DONE) return false;
            phase=Phase.HELD;
            setDirty();
            switch (previous) {
                case PICKUP -> {
                    var before=a.source.getItem(0).copy();
                    cargo=a.source.removeItem(0,plan.count);
                    before.shrink(plan.count);
                    if (cargo.getCount()!=plan.count || !ItemStack.matches(before,a.source.getItem(0))
                            || !CheeseBarrel.ready(l,plan.receiver,cargo)) return false;
                    mark(a.source,Phase.SEAL);
                    phase=Phase.SEAL;
                }
                case SEAL -> {
                    if (!CheeseBarrel.start(l,pos,id,cargo) || !cargo.isEmpty()) return false;
                    mark(a.source,Phase.WAIT);
                    phase=Phase.WAIT;
                }
                case WAIT -> {
                    var next=withCloth?Phase.FINISH:Phase.DONE;
                    mark(a.source,next);
                    phase=next;
                }
                case FINISH -> {
                    var before=a.source.getItem(1).copy();
                    int quantity=2*plan.count;
                    cargo=a.source.removeItem(1,quantity);
                    before.shrink(quantity);
                    if (cargo.getCount()!=quantity || !ItemStack.matches(before,a.source.getItem(1))
                            || !CheeseCurd.ready(l,plan.receiver,id,cargo)) return false;
                    mark(a.source,Phase.CLOTH);
                    phase=Phase.CLOTH;
                }
                case CLOTH -> {
                    if (!CheeseCurd.start(l,pos,id,cargo) || !cargo.isEmpty()) return false;
                    mark(a.source,Phase.CURDS);
                    phase=Phase.CURDS;
                }
                case CURDS -> {
                    cargo=CheeseCurd.collect(l,pos,id);
                    if (cargo.getCount()!=2*plan.count || !CheeseCurd.collected(l,pos,id)) return false;
                    var image=KitchenReadiness.detached(l,cargo);
                    created=CourierFood.date(image.save(l.registryAccess()));
                    if (created<0 || CourierFood.inspect(image,created)!=CourierFood.State.FRESH) return false;
                    mark(a.source,Phase.DELIVER);
                    phase=Phase.DELIVER;
                }
                case DELIVER -> {
                    if (!a.source.getItem(2).isEmpty()) return false;
                    var freshness=CourierFood.inspect(KitchenReadiness.detached(l,cargo),created);
                    if (freshness!=CourierFood.State.FRESH && freshness!=CourierFood.State.SPOILED) return false;
                    spoiled=freshness==CourierFood.State.SPOILED;
                    try { a.source.setItem(2,cargo); }
                    finally { if (ItemStack.matches(cargo,a.source.getItem(2))) cargo=ItemStack.EMPTY; }
                    if (!cargo.isEmpty()) return false;
                    mark(a.source,Phase.DONE);
                    phase=Phase.DONE;
                }
                case WHEEL_PICKUP -> {
                    var before=a.source.getItem(2).copy();
                    cargo=a.source.removeItem(2,3);
                    before.shrink(3);
                    if (cargo.getCount()!=3 || !ItemStack.matches(before,a.source.getItem(2))
                            || !wheel.ready(l,cargo)) return false;
                    mark(a.source,Phase.WHEEL_SEAL);
                    phase=Phase.WHEEL_SEAL;
                }
                case WHEEL_SEAL -> {
                    if (!wheel.start(l,cargo) || !cargo.isEmpty() || !wheel.spent(l)) return false;
                    mark(a.source,Phase.WHEEL_WAIT);
                    phase=Phase.WHEEL_WAIT;
                }
                case WHEEL_WAIT -> {
                    cargo=wheel.collect(l);
                    if (!head(cargo) || !wheel.collected(l) || !wheel.spent(l)) return false;
                    mark(a.source,Phase.WHEEL_DELIVER);
                    phase=Phase.WHEEL_DELIVER;
                }
                case WHEEL_DELIVER -> {
                    if (!a.source.getItem(3).isEmpty()) return false;
                    try { a.source.setItem(3,cargo); }
                    finally { if (ItemStack.matches(cargo,a.source.getItem(3))) cargo=ItemStack.EMPTY; }
                    if (!cargo.isEmpty()) return false;
                    mark(a.source,Phase.DONE);
                    phase=Phase.DONE;
                }
                default -> throw new IllegalStateException("Нет действующего заказа");
            }
            return true;
        }
    }

    static boolean head(ItemStack stack) {
        return stack.getCount()==1 && stack.getComponentsPatch().isEmpty()
                && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("firmalife:gouda_wheel");
    }

    @Override CompoundTag encode(CompoundTag root) {
        var rows=new ListTag();
        for (var b:workers.values()) {
            var p=b.plan;
            var tag=new CompoundTag();
            tag.putUUID("Order",b.id);
            tag.putUUID("Town",p.town);
            tag.putUUID("Owner",p.owner);
            tag.putLong("Core",p.core.asLong());
            tag.putUUID("Worker",p.worker);
            tag.putUUID("Vacancy",p.vacancy);
            tag.putLong("Work",p.work.asLong());
            tag.putLong("Barrel",p.receiver.asLong());
            tag.putInt("Count",p.count);
            tag.putBoolean("WithCloth",b.withCloth);
            tag.putString("Phase",b.phase.name());
            if (b.created>=0) tag.putLong("Created",b.created);
            if (b.wheel!=null) {
                var wheel=new CompoundTag();
                wheel.putUUID("Order",b.wheel.order());
                wheel.putLong("Receiver",b.wheel.receiver().asLong());
                wheel.putInt("SaltWater",b.wheel.saltWater());
                tag.put("Wheel",wheel);
            }
            if (b.spoiled) tag.putBoolean("Spoiled",true);
            if (!b.cargo.isEmpty()) tag.put("Cargo",b.cargo.save(lookup));
            rows.add(tag);
        }
        root.put("Batches",rows);
        return root;
    }

    static CheeseJob load(CompoundTag root,HolderLookup.Provider lookup) {
        var book=new CheeseJob(lookup);
        try {
            header(root);
            var ids=new java.util.HashSet<UUID>();
            var barrels=new java.util.HashSet<BlockPos>();
            for (var value:rows(root,"Batches",LIMIT)) {
                var row=(CompoundTag)value;
                var p=new Plan(row.getUUID("Town"),row.getUUID("Owner"),BlockPos.of(number(row,"Core")),
                        row.getUUID("Worker"),row.getUUID("Vacancy"),BlockPos.of(number(row,"Work")),
                        BlockPos.of(number(row,"Barrel")),numberInt(row,"Count"));
                var phase=Phase.valueOf(row.getString("Phase"));
                var b=book.new Batch(row.getUUID("Order"),p,phase);
                require(!row.contains("WithCloth") || row.contains("WithCloth",CompoundTag.TAG_BYTE),"Повреждено поручение");
                b.withCloth=row.getBoolean("WithCloth");
                if (!b.withCloth) require(phase!=Phase.FINISH && phase!=Phase.CLOTH && phase!=Phase.CURDS
                        && phase!=Phase.DELIVER,"Расход ткани не согласован");
                if (row.contains("Created")) {
                    b.created=number(row,"Created");
                    require(b.created>=0 && b.withCloth && (phase==Phase.DELIVER || phase==Phase.DONE || phase==Phase.HELD
                            || row.contains("Wheel")),
                            "Неожиданная дата партии");
                }
                b.spoiled=row.getBoolean("Spoiled");
                require(!b.spoiled || b.created>=0 && (phase==Phase.DONE || phase==Phase.HELD),"Неверная запись порчи");
                boolean forming=phase==Phase.WHEEL_PICKUP || phase==Phase.WHEEL_SEAL
                        || phase==Phase.WHEEL_WAIT || phase==Phase.WHEEL_DELIVER;
                if (row.contains("Wheel")) {
                    var tag=row.getCompound("Wheel");
                    b.wheel=new WheelPlan(p,new CheeseWheelBatch(tag.getUUID("Order"),p.receiver,
                            BlockPos.of(number(tag,"Receiver")),numberInt(tag,"SaltWater"),b.created)).batch;
                    require(!b.spoiled && (forming || phase==Phase.DONE || phase==Phase.HELD)
                            && ids.add(b.wheel.order()) && (phase==Phase.DONE || barrels.add(b.wheel.receiver())),
                            "Повтор партии сгустков или пересечение бочек");
                } else require(!forming,"Нет привязки к партии сгустков");
                if (row.contains("Cargo")) {
                    b.cargo=ItemStack.parse(lookup,row.get("Cargo").copy()).orElseThrow();
                    require(CourierFood.validImage(row.get("Cargo"),b.cargo,lookup),"Изменённый груз");
                }
                if (phase==Phase.SEAL) require(b.cargo.getCount()==p.count && b.cargo.getComponentsPatch().isEmpty()
                        && BuiltInRegistries.ITEM.getKey(b.cargo.getItem()).toString().equals("firmalife:rennet"),"Сычуг");
                else if (phase==Phase.CLOTH) require(b.cargo.getCount()==2*p.count && cloth(b.cargo,2*p.count),"Ткань");
                else if (phase==Phase.DELIVER) require(b.created>=0 && b.cargo.getCount()==2*p.count && BuiltInRegistries.ITEM.getKey(
                        b.cargo.getItem()).toString().equals("firmalife:food/milk_curd"),"Сгустки");
                else if (phase==Phase.WHEEL_SEAL) {
                    var image=row.getCompound("Cargo");
                    var patch=image.getCompound("components");
                    long date=CourierFood.date(image);
                    require(b.cargo.getCount()==3 && BuiltInRegistries.ITEM.getKey(b.cargo.getItem()).toString()
                            .equals("firmalife:food/milk_curd") && patch.size()==1 && patch.getCompound("tfc:food").size()==1
                            && (date==b.created || date==CourierFood.ROTTEN
                            && CourierFood.inspect(b.cargo,b.created)==CourierFood.State.SPOILED),"Груз для формовки");
                }
                else if (phase==Phase.WHEEL_DELIVER) require(head(b.cargo),"Головка гауды");
                else require(phase==Phase.HELD || b.cargo.isEmpty(),"Лишний груз");
                require(!p.worker.equals(LandBook.NONE) && !p.vacancy.equals(LandBook.NONE)
                        && !p.town.equals(LandBook.NONE) && !p.owner.equals(LandBook.NONE),"Пустая привязка");
                require(ids.add(b.id) && book.workers.putIfAbsent(p.worker,b)==null
                        && (phase==Phase.DONE || barrels.add(p.receiver)),"Повтор заказа");
            }
        } catch (RuntimeException invalid) { book.quarantine(root,invalid); }
        return book;
    }

    private static int numberInt(CompoundTag tag,String key) {
        require(tag.contains(key,CompoundTag.TAG_INT),"Пропущено количество");
        return tag.getInt(key);
    }
}
