package frontier;

import frontier.SettlementService.Context;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import static frontier.Territory.require;

/** The inspector is a salaried employee. A visit never authorizes a withdrawal or a transfer of stock. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class WarehouseVisit {
    private WarehouseVisit() {}
    record Call(UUID id,UUID worker,UUID job,long start,WarehouseWalk route) {
        Call(UUID id,UUID worker,UUID job,long start) {
            this(id,worker,job,start,new WarehouseWalk());
            require(start>=0,"Нет времени вызова");
        }
        CompoundTag save() {
            var t=new CompoundTag();
            t.putUUID("Booking",id); t.putUUID("Worker",worker); t.putUUID("Job",job);
            t.putLong("Start",start);
            return t;
        }
        static Call load(CompoundTag t) {
            return new Call(t.getUUID("Booking"),t.getUUID("Worker"),t.getUUID("Job"),SettlementData.number(t,"Start"));
        }
    }

    static boolean pending(ServerLevel level,UUID worker) {
        var land=Territory.get(level);
        return land.quarantined() || land.inspecting(worker) || IrrigationBuild.pending(level,worker)
                || HomeBuild.pending(level,worker);
    }

    static boolean paid(SettlementPayroll.Account a,long core,long today) {
        return a!=null && a.core()==core && a.status()==SettlementPayroll.Status.OPEN
                && a.reason()==SettlementPayroll.Reason.NONE && a.settledDay()==today
                && a.owed()==0 && a.lastPaidRev()>0 && a.paidTotal()>=SettlementRoles.get().dailyWageSpur;
    }

    private static boolean working(ServerLevel level) {
        return ResidentRoutinePolicy.get().phase(level.getDayTime()).activity()==ResidentRoutinePolicy.Activity.WORK;
    }

    static Mob employee(Context c,Call call) {
        var level=c.level();
        var town=c.town();
        var r=town.resident(call.worker());
        var job=town.vacancy(call.job());
        var payroll=SettlementPayroll.get(level);
        require(working(level),"Вызывайте строителя в рабочую смену");
        require(job!=null && r!=null && job.id().equals(r.vacancy()) && "builder".equals(job.role())
                && "minecraft:chest".equals(job.workBlock()) && r.phase()==SettlementRoster.Phase.HIRED
                && r.missingSince()<0 && SettlementService.available(level,job)
                && Territory.get(level).inside(town.id(),BlockPos.of(job.work())),
                "Проверьте договор строителя, жильё и рабочий сундук");
        require(!payroll.quarantined() && !payroll.held(town.core())
                && paid(payroll.account(call.worker()),town.core(),SettlementService.day(level)),
                "Оплатите ставку строителя · 64 spur за день");
        require(!MunicipalLunch.pending(level,call.worker()),"Строитель занят обедом");
        var found=EasyNpcBridge.find(call.worker(),level);
        require(found.ok() && found.handle()!=null
                && EasyNpcBridge.owned(SettlementService.identity(level,town,call.worker()),level,found.handle())
                && EasyNpcBridge.entity(found.handle()) instanceof Mob,"Строитель недоступен");
        var mob=(Mob)EasyNpcBridge.entity(found.handle());
        require(level.getEntity(call.worker())==mob && mob.isAlive() && !mob.isPassenger() && !mob.isRemoved(),
                "Строитель недоступен");
        return mob;
    }

    static Call select(Context c,UUID id) {
        return select(c,id,call->call);
    }

    static <T> T select(Context c,UUID id,java.util.function.Function<Call,T> check) {
        var level=c.level();
        var land=Territory.get(level);
        require(land.visit(id)==null,"Строитель уже вызван");
        String issue="Наймите строителя с рабочим сундуком";
        for (var r:c.town().residents().stream().sorted(Comparator.comparing(SettlementRoster.Resident::npc)).toList()) {
            var job=c.town().vacancy(r.vacancy());
            if (job==null || !"builder".equals(job.role())) continue;
            try {
                require(!pending(level,r.npc()),"Строитель занят другим поручением");
                var call=new Call(id,r.npc(),job.id(),level.getGameTime());
                employee(c,call);
                return check.apply(call);
            } catch (IllegalArgumentException|IllegalStateException unavailable) {
                issue=unavailable.getMessage();
            }
        }
        throw new IllegalStateException(issue);
    }

    static void send(Context c,Call call,UUID expected) {
        require(call.worker().equals(expected),"Исполнитель изменился. Обновите смету");
        require(SettlementService.checkEvidence(c.level(),c.town(),false),"Проверьте казну и ведомость");
        employee(c,call);
        Territory.get(c.level()).dispatch(call);
    }

    private static boolean advance(Context c,Call call,WarehouseReservation plan) {
        var l=c.level();
        var mob=employee(c,call);
        var entrance=WarehousePlan.at(plan.corner,plan.front,2,0,-1);
        var target=WarehousePlan.at(plan.corner,plan.front,2,0,2);
        require(l.hasChunkAt(entrance) && l.hasChunkAt(target) && l.mayInteract(c.actor(),target)
                && CourierAccess.permitted(l,c.actor(),new BlockPos[]{mob.blockPosition(),entrance,target}),
                "Проверьте проход к навесу");
        if (!call.route().approach(l,mob,entrance,target)) return false;
        require(mob.onGround() && mob.distanceToSqr(Vec3.atBottomCenterOf(target))<=2.25,"Нет опоры перед сундуками");
        require(SettlementService.checkEvidence(l,c.town(),false),"Проверьте ведомость строителя");
        var report=WarehouseBuildInspection.inspect(c,call.id(),plan,plan.wood());
        Territory.get(l).acceptWarehouse(c.town().id(),c.actor().getUUID(),call,plan.wood(),report);
        return true;
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel l) || l.getGameTime()%5!=0) return;
        var land=Territory.get(l);
        if (land.quarantined()) return;
        for (var call:land.inspections()) {
            var p=land.parcel(call.id());
            var owner=l.players().stream().filter(a->a.getUUID().equals(p.owner())).findFirst().orElse(null);
            String message;
            try {
                long elapsed=l.getGameTime()-call.start();
                require(elapsed>=0 && elapsed<900 && working(l),"Вызов истёк. Повторите в рабочую смену");
                var town=SettlementRoster.get(l).town(p.town());
                require(town!=null,"Проверьте договор строителя");
                // After a restart, allow the owner and the employee to load before rebuilding the path.
                if (owner==null || l.getEntity(call.worker())==null) {
                    call.route().stop(l.getEntity(call.worker()) instanceof Mob mob?mob:null);
                    continue;
                }
                var c=WarehousePlan.access(owner,BlockPos.of(town.core()));
                require(c.town()==town,"Проверьте поселение");
                if (!advance(c,call,land.warehouse(p.town(),p.owner(),p.id()))) continue;
                message="Склад принят строителем. Права на содержимое не изменились";
            } catch (IllegalStateException|IllegalArgumentException denied) {
                message="Приёмка отложена. "+denied.getMessage();
                land.recall(call);
            }
            call.route().stop(l.getEntity(call.worker()) instanceof Mob mob?mob:null);
            if (owner!=null) owner.displayClientMessage(net.minecraft.network.chat.Component.literal(message),false);
        }
    }
}
