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
    enum Phase { PICKUP, SEAL, WAIT, FINISH, CLOTH, CURDS, DELIVER, DONE, HELD }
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
        return book.quarantined() || book.workers.values().stream().anyMatch(b->b.phase!=Phase.DONE
                && receiver.equals(b.plan.receiver));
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

    static Access access(Context c,Plan p) {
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
        require(active(l,worker)==null && !occupied(l,receiver),"Сыровар или бочка уже заняты");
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
        var tag=SownStrip.marker(a.barrel);
        tag.putUUID(MARK,b.id);
        a.barrel.setComponents(DataComponentMap.builder().addAll(a.barrel.components())
                .set(DataComponents.CUSTOM_DATA,CustomData.of(tag)).build());
        a.barrel.setChanged();
        b.phase=Phase.PICKUP;
        return b;
    }

    final class Batch {
        final UUID id;
        final Plan plan;
        private Phase phase;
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
        String status(Context c) {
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

        private Access resolve(ServerLevel l) {
            if (phase==Phase.HELD || phase==Phase.DONE || active(l,plan.worker)!=this) return null;
            var owner=l.players().stream().filter(a->a.getUUID().equals(plan.owner)).findFirst().orElse(null);
            if (owner==null) return null;
            Access a;
            try { a=access(LandFoundation.context(owner,plan.core),plan); }
            catch (IllegalArgumentException | IllegalStateException unavailable) { return null; }
            var chest=a.source.getPersistentData();
            var barrel=SownStrip.marker(a.barrel);
            if (!chest.hasUUID(MARK) || !id.equals(chest.getUUID(MARK)) || !phase.name().equals(chest.getString(STEP))
                    || !barrel.hasUUID(MARK) || !id.equals(barrel.getUUID(MARK))) return null;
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
            return phase==Phase.PICKUP || phase==Phase.FINISH || phase==Phase.DELIVER ? plan.work : plan.receiver;
        }

        BlockPos target(ServerLevel l) {
            if (resolve(l)==null) return null;
            if (phase==Phase.WAIT && CheeseBarrel.stage(l,plan.receiver,id)!=CheeseBarrel.Stage.DONE) return null;
            if (phase==Phase.CURDS && CheeseCurd.stage(l,plan.receiver,id)!=CheeseBarrel.Stage.DONE) return null;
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
                default -> throw new IllegalStateException("Нет действующего заказа");
            }
            return true;
        }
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
                    require(b.created>=0 && b.withCloth && (phase==Phase.DELIVER || phase==Phase.DONE || phase==Phase.HELD),
                            "Неожиданная дата партии");
                }
                b.spoiled=row.getBoolean("Spoiled");
                require(!b.spoiled || b.created>=0 && (phase==Phase.DONE || phase==Phase.HELD),"Неверная запись порчи");
                if (row.contains("Cargo")) {
                    b.cargo=ItemStack.parse(lookup,row.get("Cargo").copy()).orElseThrow();
                    require(CourierFood.validImage(row.get("Cargo"),b.cargo,lookup),"Изменённый груз");
                }
                if (phase==Phase.SEAL) require(b.cargo.getCount()==p.count && b.cargo.getComponentsPatch().isEmpty()
                        && BuiltInRegistries.ITEM.getKey(b.cargo.getItem()).toString().equals("firmalife:rennet"),"Сычуг");
                else if (phase==Phase.CLOTH) require(b.cargo.getCount()==2*p.count && cloth(b.cargo,2*p.count),"Ткань");
                else if (phase==Phase.DELIVER) require(b.created>=0 && b.cargo.getCount()==2*p.count && BuiltInRegistries.ITEM.getKey(
                        b.cargo.getItem()).toString().equals("firmalife:food/milk_curd"),"Сгустки");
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
