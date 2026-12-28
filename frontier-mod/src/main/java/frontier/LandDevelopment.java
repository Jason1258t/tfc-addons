package frontier;

import frontier.SettlementService.Context;
import frontier.SurveyOrder.Phase;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import static frontier.Territory.require;

/** One authenticated municipal artisan per expedition. The owner approves only after a physical return. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class LandDevelopment {
    private LandDevelopment() {}
    public record View(UUID id,UUID worker,BlockPos low,BlockPos high,int area,int budget,int held,int paid,
                       int visited,int total,String phase,String status) {}
    private static View view(SurveyOrder j) {
        return new View(j.id,j.worker,j.low,j.high,j.area,SurveyOrder.ALLOWANCE,j.held(),j.paid(),j.visited,
                SurveyOrder.CORNERS,j.phase.name(),j.status);
    }
    public static List<BlockPos> points(View v) {
        var a=v.low.above();
        var b=new BlockPos(v.high.getX(),a.getY(),v.high.getZ());
        return List.of(a,new BlockPos(b.getX(),a.getY(),a.getZ()),b,new BlockPos(a.getX(),a.getY(),b.getZ()));
    }
    private static Territory access(Context c) {
        var level=c.level();
        var a=c.actor();
        require(a.level()==level && a.isAlive() && a.mayBuild() && !a.isSpectator()
                && a.getUUID().equals(c.town().owner()) && !c.roster().quarantined()
                && SettlementService.context(a,BlockPos.of(c.town().core()),false).town()==c.town()
                && level.getBlockEntity(BlockPos.of(c.town().core()))==c.core(),"Нет доступа к поселению");
        return Territory.get(level);
    }
    public static int limit(Context c) {
        access(c);
        return SettlementService.hiringOpen(c.core())?YardGrowth.limit(c):0;
    }
    public static int reserved(Context c) {
        return access(c).outstanding().stream().filter(j->j.town.equals(c.town().id()) && j.live()).mapToInt(j->j.area).sum();
    }
    public static List<View> list(Context c) {
        return access(c).history().stream().filter(j->j.town.equals(c.town().id())).map(LandDevelopment::view).toList();
    }
    /** Gross survey allowances, independent of the regular payroll and any wallet debits. */
    public static int earnings(Context c,UUID worker) {
        return access(c).earnings(c.town().id(),worker);
    }

    static boolean pending(ServerLevel level,UUID worker) {
        var land=Territory.get(level);
        return land.quarantined() || land.outstanding().stream().anyMatch(j->j.worker.equals(worker));
    }
    private static SettlementRoster.Vacancy artisan(Context c,UUID worker) {
        var t=c.town();
        var r=t.resident(worker);
        var account=SettlementPayroll.get(c.level()).account(worker);
        require(r!=null && r.phase()==SettlementRoster.Phase.HIRED && r.missingSince()<0
                && account!=null && account.core()==t.core() && account.status()==SettlementPayroll.Status.OPEN
                && account.reason()==SettlementPayroll.Reason.NONE && account.owed()==0,
                "Нужен нанятый муниципальный ремесленник с жильём и оплаченным договором");
        var v=t.vacancy(r.vacancy());
        require(v!=null && v.role().equals("artisan") && v.workBlock().equals("minecraft:chest")
                && Territory.get(c.level()).inside(t.id(),BlockPos.of(v.work())),
                "Рабочее место землемера — сундук ремесленника в поселении");
        return v;
    }
    private static SurveyOrder owned(Context c,UUID id) {
        var j=access(c).survey(id);
        require(j!=null && j.town.equals(c.town().id()) && j.owner.equals(c.actor().getUUID()),"Чужой или неизвестный проект");
        return j;
    }
    private static void site(Context c,SurveyOrder j) {
        var l=c.level();
        require(l.isInWorldBounds(j.low) && l.isInWorldBounds(j.high)
                && l.getWorldBorder().isWithinBounds(j.low) && l.getWorldBorder().isWithinBounds(j.high)
                && l.hasChunksAt(j.low,j.high),"Нужен загруженный участок в пределах мира");
        var chunks=new ArrayList<BlockPos>();
        for (int x=j.low.getX();x<=j.high.getX();x++) for (int z=j.low.getZ();z<=j.high.getZ();z++) {
            var p=new BlockPos(x,j.low.getY(),z);
            require(l.mayInteract(c.actor(),p),"Недоступная точка "+p.toShortString());
            if ((x==j.low.getX() || (x&15)==0) && (z==j.low.getZ() || (z&15)==0)) chunks.add(p);
        }
        require(CourierAccess.permitted(l,c.actor(),chunks.toArray(BlockPos[]::new)),"Проверьте приваты участка");
    }
    private static BlockPos min(BlockPos a,BlockPos b) {
        return new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()));
    }
    private static BlockPos max(BlockPos a,BlockPos b) {
        return new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ()));
    }
    private static SurveyOrder draft(Context c,UUID id,UUID worker,BlockPos a,BlockPos b) {
        var land=access(c);
        var town=c.town();
        var lo=min(a,b);
        var hi=max(a,b);
        int extra=land.previewExpand(town.id(),lo,hi,limit(c))-land.area(town.id());
        require(!land.holds(town.id()) && !pending(c.level(),worker),"Сначала завершите предыдущий выезд");
        require(!MunicipalLunch.pending(c.level(),worker),"Сначала завершите обед и верните миску");
        var v=artisan(c,worker);
        require(town.treasury()!=null,"Нет казны");
        var j=new SurveyOrder(id,town.id(),town.owner(),worker,v.id(),BlockPos.of(town.treasury()),BlockPos.of(v.work()),lo,hi,extra);
        site(c,j);
        return j;
    }

    public static View preview(Context c,UUID worker,BlockPos low,BlockPos high) {
        var j=draft(c,null,worker,low,high);
        String status="Надбавка за полный обход после сдачи рейки. В сундуке нужны палка и лист бумаги";
        try { SurveyFunds.fund(c,j,false); }
        catch (IllegalArgumentException | IllegalStateException issue) { status=issue.getMessage(); }
        return new View(null,worker,j.low,j.high,j.area,SurveyOrder.ALLOWANCE,0,0,0,SurveyOrder.CORNERS,"PREVIEW",status);
    }
    public static View start(Context c,UUID id,UUID worker,BlockPos low,BlockPos high) {
        Objects.requireNonNull(id);
        if (access(c).survey(id)!=null) {
            var j=owned(c,id);
            require(j.worker.equals(worker) && j.low.equals(min(low,high)) && j.high.equals(max(low,high)),
                    "Номер выезда уже использован");
            return view(j);
        }
        var j=draft(c,id,worker,low,high);
        actor(c,j);
        SurveyFunds.fund(c,j,true);
        return view(j);
    }

    public static View pause(Context c,UUID id) {
        var j=owned(c,id);
        require(j.live() && j.phase!=Phase.READY,"Обследование завершено");
        stop(c.level(),c.town(),j);
        j.phase=Phase.PAUSED;
        j.status="Выезд приостановлен по указанию владельца";
        access(c).updated(j);
        return view(j);
    }
    public static View resume(Context c,UUID id) {
        var j=owned(c,id);
        require(j.phase==Phase.PAUSED || j.phase==Phase.BLOCKED,"Заказ не приостановлен");
        site(c,j);
        actor(c,j);
        SurveyFunds.verifyTill(c,j);
        j.phase=Phase.WALKING;
        j.retry=0;
        j.status="Продолжение выезда";
        access(c).updated(j);
        return view(j);
    }
    public static View cancel(Context c,UUID id) {
        var j=owned(c,id);
        if (j.phase==Phase.CANCELLED) return view(j);
        require(j.live(),"Граница уже утверждена");
        var land=access(c);
        SurveyFunds.refund(c,j);
        j.phase=Phase.CANCELLED;
        j.status=j.kit?"Отмена, вернуть инструмент":"Освоение отменено";
        land.updated(j);
        stop(c.level(),c.town(),j);
        return view(j);
    }
    public static View approve(Context c,UUID id) {
        var j=owned(c,id);
        if (j.phase==Phase.APPROVED) return view(j);
        require(j.phase==Phase.READY,"Сначала дождитесь возвращения землемера");
        var land=access(c);
        var till=SurveyFunds.verifyTill(c,j);
        int limit=limit(c);
        LandSurvey.scanExpansion(c,j.low,j.high,()->land.expand(j.town,j.low,j.high,limit,j.id));
        SurveyFunds.approve(till);
        return view(j);
    }

    private static Mob actor(Context c,SurveyOrder j) {
        var level=c.level();
        var v=artisan(c,j.worker);
        var found=EasyNpcBridge.find(j.worker,level);
        require(j.vacancy.equals(v.id()) && v.work()==j.work.asLong() && found.ok() && found.handle()!=null
                && EasyNpcBridge.owned(SettlementService.identity(level,c.town(),j.worker),level,found.handle())
                && EasyNpcBridge.entity(found.handle()) instanceof Mob,"Проверьте исполнителя и место работы");
        var npc=(Mob)EasyNpcBridge.entity(found.handle());
        require(npc==level.getEntity(j.worker) && npc.isAlive() && !npc.isPassenger() && !npc.isRemoved(),
                "Землемер недоступен");
        return npc;
    }
    private static void stop(ServerLevel level,SettlementRoster.Town town,SurveyOrder j) {
        if (j.local!=null) {
            var mob=j.walker.get();
            j.local.stop();
            if (mob!=null) mob.goalSelector.removeGoal(j.local);
            j.local=null;
            j.walker=null;
        }
        if (j.target!=null && town!=null)
            EasyNpcBridge.stopRoutine(SettlementService.identity(level,town,j.worker),level,j.target);
        j.target=null;
    }
    private static boolean clear(ServerLevel l,BlockPos p) {
        return l.hasChunkAt(p) && l.isInWorldBounds(p) && l.getWorldBorder().isWithinBounds(p)
                && l.isEmptyBlock(p) && l.isEmptyBlock(p.above())
                && l.getBlockState(p.below()).isFaceSturdy(l,p.below(),Direction.UP);
    }
    private static BlockPos workSpot(ServerLevel l,SurveyOrder j) {
        var sides=new ArrayList<BlockPos>();
        for (var d:Direction.Plane.HORIZONTAL) if (clear(l,j.work.relative(d))) sides.add(j.work.relative(d));
        require(!sides.isEmpty(),"Нет прохода к рабочему сундуку");
        return sides.get(Math.floorMod(j.approach,sides.size()));
    }

    // Keep ordinary navigation on terrain. A short flat service walk is a fallback only.
    private static boolean arrived(Context c,SurveyOrder j,Mob npc,BlockPos target,boolean atWork) {
        var level=c.level();
        var id=SettlementService.identity(level,c.town(),j.worker);
        if (j.target!=null && !target.equals(j.target)) stop(level,c.town(),j);
        j.target=target;
        // Easy NPC can cross the chest lid on the last step. observeRoutine removes
        // its travel objective inside 1.5 blocks, which freezes a descending NPC
        // before its feet reach the ground. Keep travel enabled until it lands.
        if (!npc.onGround() && npc.distanceToSqr(Vec3.atBottomCenterOf(target))<=2.25) {
            require(EasyNpcBridge.enableSurveyTravel(id,level,npc),"Не удалось продолжить спуск к цели");
            return false;
        }
        if (j.local!=null) {
            if (j.walker.get()==npc && j.local.canUse()
                    && npc.goalSelector.getAvailableGoals().stream().anyMatch(g->g.getGoal()==j.local)) {
                return j.local.state()==PostRoute.State.WAITING
                        && npc.distanceToSqr(Vec3.atBottomCenterOf(target))<.16;
            }
        } else {
            var motion=EasyNpcBridge.observeRoutine(id,level,target);
            if (motion==EasyNpcBridge.RoutineMotion.ARRIVED) return true;
            if (motion==EasyNpcBridge.RoutineMotion.MOVING) return false;
            var requested=EasyNpcBridge.requestRoutine(id,level,target,64);
            if (requested==EasyNpcBridge.RoutineMotion.MOVING) return false;
            var route=new PostRoute(level,npc,npc.blockPosition());
            if (route.request(target,60) && EasyNpcBridge.enableSurveyTravel(id,level,npc)) {
                j.walker=new java.lang.ref.WeakReference<>(npc);
                j.local=route;
                npc.goalSelector.addGoal(0,route);
                return false;
            }
        }
        if (atWork) j.approach++;
        throw new IllegalStateException("Нет пути к точке "+target.toShortString());
    }
    private static void advance(Context c,SurveyOrder j) {
        var level=c.level();
        var npc=actor(c,j);
        boolean returning=j.kit && (j.visited==SurveyOrder.CORNERS || !j.live());
        var atWork=!j.kit || returning;
        var target=atWork?workSpot(level,j):points(view(j)).get(j.visited);
        require(clear(level,target) && level.mayInteract(c.actor(),target)
                && CourierAccess.permitted(level,c.actor(),new BlockPos[]{target,npc.blockPosition()}),
                "Недоступна точка "+target.toShortString());
        if (j.live()) {
            require(SettlementService.hiringOpen(c.core()),"Восстановите факторию");
            SurveyFunds.verifyTill(c,j);
        }
        if (!arrived(c,j,npc,target,atWork)) {
            if (j.live()) j.phase=Phase.WALKING;
            j.status=(returning?"Возвращение ":"Переход ")+target.toShortString();
            return;
        }
        require(npc.onGround() && npc.distanceToSqr(Vec3.atBottomCenterOf(target))<=2.25,"Нет опоры у цели");
        stop(level,c.town(),j);
        if (!j.kit) {
            SurveyFunds.collect(c,j);
            j.phase=Phase.WALKING;
            j.status="Рейка и бумага получены";
        } else if (returning) {
            SurveyFunds.deposit(c,j);
            j.status=j.live()?"Нужно утверждение границы":"Инструмент возвращён";
        } else {
            site(c,j);
            SurveyFunds.verifyKit(c,j);
            j.phase=Phase.WALKING;
            j.mark();
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.getGameTime()%10!=0) return;
        var land=Territory.get(level);
        if (land.quarantined()) return;
        for (var j:List.copyOf(land.outstanding())) {
            if (!j.needsWorker() || j.phase==Phase.PAUSED || j.retry>level.getGameTime()) continue;
            var town=SettlementRoster.get(level).town(j.town);
            var prior=view(j);
            try {
                var player=level.players().stream().filter(a->a.getUUID().equals(j.owner)).findFirst().orElse(null);
                require(town!=null && player!=null,"Ожидание владельца");
                var c=SettlementService.context(player,BlockPos.of(town.core()),false);
                require(owned(c,j.id)==j,"Проверьте заказ");
                advance(c,j);
            } catch (IllegalArgumentException | IllegalStateException blocked) {
                stop(level,town,j);
                if (j.live()) j.phase=Phase.BLOCKED;
                j.status=blocked.getMessage()==null?"Нужна сверка":blocked.getMessage();
                j.retry=level.getGameTime()+40;
            }
            if (!prior.equals(view(j))) land.updated(j);
        }
    }
}
