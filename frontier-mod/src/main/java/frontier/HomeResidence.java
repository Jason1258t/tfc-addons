package frontier;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import org.jetbrains.annotations.Nullable;
import static frontier.Territory.require;

/** A room is part of the building. A tenancy is the existing reservation on a vacancy. */
public final class HomeResidence {
    private HomeResidence() {}

    public static List<SettlementRoster.Resident> candidates(SettlementRoster.Town town) {
        return town.residents().stream().filter(r->r.phase()==SettlementRoster.Phase.HIRED).toList();
    }

    /** Read-only hints for a builder vacancy. Never infer availability from a missing occupant. */
    public static List<BlockPos> freeBeds(SettlementService.Context c) {
        if (c.roster().quarantined() || c.roster().town(c.town().id())!=c.town()
                || c.actor().serverLevel()!=c.level() || !c.actor().isAlive() || c.actor().isSpectator()
                || !c.actor().mayBuild() || !c.actor().getUUID().equals(c.town().owner())) return List.of();
        return c.town().homes().stream().filter(c.town()::freeHome).map(BlockPos::of).filter(head->{
            try {
                return HomeStaff.freeBed(c,head).equals(head);
            } catch (IllegalArgumentException|IllegalStateException unavailable) {
                return false;
            }
        }).sorted().toList();
    }

    /** A vacancy can hold a bed without having an occupant. Consult freeHome before allocating it. */
    public static @Nullable UUID occupant(SettlementRoster.Town town,BlockPos head) {
        for (var person:town.residences()) if (person.bed()==head.asLong()) return person.npc();
        return null;
    }

    /** Also guard the older settlement commands. A second town must not claim the bed during construction. */
    static @Nullable UUID booking(ServerLevel level,BlockPos head) {
        var land=Territory.get(level);
        var parcel=land.at(head);
        return parcel!=null && land.home(parcel.id())!=null ? parcel.id() : null;
    }

    static void validateBed(SettlementService.Context c,BlockPos head) {
        var id=booking(c.level(),head);
        if (id!=null) require(room(c,id).head().equals(head),"В этом доме только одна штатная койка");
    }

    /** Recheck a released cottage at both invitation and hire, including automatic applicants. */
    static void recruitment(ServerLevel level,SettlementRoster.Town town,SettlementRoster.Vacancy job,
                            @Nullable ServerPlayer actor) {
        var head=BlockPos.of(job.bed());
        if (booking(level,head)==null) {
            // Outside commissioned housing preserve the existing builder check and other roles' rules.
            if ("builder".equals(job.role())) require(!sleeping(level,head),"На койке сейчас спят");
            return;
        }
        if (actor==null) actor=level.getServer().getPlayerList().getPlayer(town.owner());
        require(actor!=null && actor.serverLevel()==level,"Владелец должен подтвердить доступ к дому");
        var c=WarehousePlan.access(actor,BlockPos.of(town.core()));
        require(c.town()==town,"Обновите вакансию");
        validateBed(c,head);
    }

    /** At this point the actual applicant is present, so the two-way check uses its own pathing. */
    static void hire(SettlementService.Context c,SettlementRoster.Vacancy job,EasyNpcBridge.Handle found) {
        var id=booking(c.level(),BlockPos.of(job.bed()));
        if (id!=null) workplace(c.level(),Territory.get(c.level()).home(id),BlockPos.of(job.work()),found);
    }

    private static Mob workplace(ServerLevel level,HomePlan plan,BlockPos work,EasyNpcBridge.Handle found) {
        var stand=ResidentRoutines.adjacent(level,work);
        if (stand==null || !(EasyNpcBridge.entity(found) instanceof Mob mob))
            throw new IllegalArgumentException("Освободите место у работы · "+work.toShortString());
        commute(level,mob,plan.room(),plan.door(),stand);
        return mob;
    }

    private static HomePlan commissioned(ServerLevel level,SettlementRoster.Town town,UUID id) {
        var land=Territory.get(level);
        var parcel=land.parcel(id);
        var plan=land.home(id);
        var order=land.homeOrder(id);
        require(plan!=null && parcel.kind()==Territory.Kind.BUILDING && parcel.town().equals(town.id())
                && parcel.owner().equals(town.owner()),"Выберите свой дом в этом поселении");
        require(parcel.state()==Territory.State.ACTIVE && order!=null && order.complete(),"Дождитесь сдачи дома");
        return plan;
    }

    private static HomePlan room(SettlementService.Context c,UUID id) {
        var level=c.level();
        require(c.town().owner().equals(c.actor().getUUID()),"Выберите свой дом в этом поселении");
        var plan=commissioned(level,c.town(),id);
        var points=new BlockPos[]{plan.head(),plan.room(),plan.door(),plan.entry(),plan.approach()};
        for (var point:points) require(level.hasChunkAt(point) && level.mayInteract(c.actor(),point)
                && level.getWorldBorder().isWithinBounds(point),"Проверьте доступ к дому · "+point.toShortString());
        require(CourierAccess.permitted(level,c.actor(),points),"Нет разрешения на заселение");
        return readyRoom(level,plan);
    }

    /** Farm approval and arrival are separate. Check the room again before spawning, even offline. */
    static void arrival(ServerLevel level,SettlementRoster.Town town,BlockPos head) {
        var id=booking(level,head);
        if (id==null) return;
        var plan=commissioned(level,town,id);
        require(plan.head().equals(head),"В этом доме только одна штатная койка");
        require(level.hasChunkAt(plan.door()) && level.hasChunkAt(plan.entry()),"Загрузите вход в дом");
        readyRoom(level,plan);
    }

    private static HomePlan readyRoom(ServerLevel level,HomePlan plan) {
        require(open(level,plan),"Откройте дверь и освободите вход · "+plan.door().toShortString());
        require(plan.complete(level),"Проверьте пол, стены, кровлю, койку и дорогу · "+plan.corner().toShortString());
        var head=SettlementService.bedHead(level,plan.head());
        require(head.equals(plan.head()) && plan.room().equals(ResidentRoutines.adjacent(level,head)),
                "Освободите место у изголовья · "+head.toShortString());
        require(!sleeping(level,head),"На койке сейчас спят");
        return plan;
    }

    /** Called with an intact loaded bed after bedHead verified both halves. */
    static boolean sleeping(ServerLevel level,BlockPos head) {
        var pillow=level.getBlockState(head);
        var foot=head.relative(pillow.getValue(BedBlock.FACING).getOpposite());
        return pillow.getValue(BedBlock.OCCUPIED) || level.getBlockState(foot).getValue(BedBlock.OCCUPIED);
    }

    private static boolean open(ServerLevel level,HomePlan plan) {
        var door=level.getBlockState(plan.door());
        return door.getBlock() instanceof DoorBlock && door.getValue(DoorBlock.OPEN)
                && level.isEmptyBlock(plan.entry()) && level.isEmptyBlock(plan.entry().above());
    }

    /** Access for the nightly walk. No full structural survey on every routine update. */
    static boolean accessible(ServerLevel level,BlockPos head,BlockPos stand) {
        var id=booking(level,head);
        if (id==null) return true;
        var land=Territory.get(level);
        var plan=land.home(id);
        return land.parcel(id).state()==Territory.State.ACTIVE && plan.head().equals(head)
                && plan.room().equals(stand) && level.hasChunkAt(plan.door()) && level.hasChunkAt(plan.entry())
                && open(level,plan) && !sleeping(level,head);
    }

    /** The caller supplies identities, never a trusted location or a client-side availability flag. */
    public static void move(ServerPlayer actor,BlockPos core,UUID booking,UUID npc) {
        inspect(WarehousePlan.access(actor,core),booking,npc,true);
    }

    static void review(SettlementService.Context c,UUID booking,UUID npc) {
        inspect(c,booking,npc,false);
    }

    private static void inspect(SettlementService.Context c,UUID booking,UUID npc,boolean apply) {
        var plan=room(c,booking);
        var town=c.town();
        var level=c.level();
        var r=town.resident(npc);
        require(r!=null && r.phase()==SettlementRoster.Phase.HIRED,"Нужен нанятый работник этого поселения");
        var v=town.vacancy(r.vacancy());
        long bed=plan.head().asLong();
        if (v.bed()==bed) return;
        require(!town.homes().contains(bed) || town.freeHome(bed),"Койка уже занята");
        var mob=employee(c,npc,v);
        var stand=ResidentRoutines.adjacent(level,BlockPos.of(v.work()));
        require(stand!=null,"Освободите место у работы");
        commute(level,mob,plan.room(),plan.door(),stand);
        var source=homeAtStart(Territory.get(level),booking,mob.blockPosition());
        if (source!=null) {
            require(level.hasChunkAt(source.door()) && level.hasChunkAt(source.entry()) && open(level,source),
                    "Освободите выход из прежнего дома · "+source.door().toShortString());
            if (ResidentRoutinePolicy.get().phase(level.getDayTime()).activity()==ResidentRoutinePolicy.Activity.REST) {
                int limit=ResidentRoutinePolicy.get().maxRouteDistance;
                var from=source.room();
                var to=plan.room();
                require(from.distSqr(to)<=limit*limit && allowed(level,path(region(level,from,to),mob,from,to,limit),
                        plan.door(),source.door(),((GroundPathNavigation)mob.getNavigation()).canPassDoors()),
                        "Нет прямого пути в новый дом. Проверьте проход или переселите во время смены");
            }
        }
        require(level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                new net.minecraft.world.phys.AABB(plan.room()).inflate(0.2)).isEmpty(),
                "Освободите место у изголовья · "+plan.room().toShortString());
        if (!apply) return;
        SettlementService.moveToRoom(c,v.id(),plan.head());
        resetRest(c,npc,mob);
    }

    static Mob employee(SettlementService.Context c,UUID npc,SettlementRoster.Vacancy v) {
        var level=c.level();
        var town=c.town();
        var account=SettlementPayroll.get(level).account(npc);
        require(account!=null && account.core()==town.core() && account.status()==SettlementPayroll.Status.OPEN
                && account.reason()==SettlementPayroll.Reason.NONE,"Проверьте договор работника");
        var data=ResidentRoutineData.get(level);
        require(!data.quarantined(),"Проверьте журнал распорядка");
        var id=SettlementService.identity(level,town,npc);
        var found=EasyNpcBridge.find(npc,level);
        require(found.ok() && found.handle()!=null && EasyNpcBridge.owned(id,level,found.handle()),
                "Дождитесь работника в поселении");
        var work=BlockPos.of(v.work());
        require(level.hasChunkAt(work) && BuiltInRegistries.BLOCK.getKey(level.getBlockState(work).getBlock())
                .toString().equals(v.workBlock()),"Восстановите рабочее место · "+work.toShortString());
        if (!(EasyNpcBridge.entity(found.handle()) instanceof Mob mob))
            throw new IllegalArgumentException("Дождитесь работника в поселении");
        return mob;
    }

    static void resetRest(SettlementService.Context c,UUID npc,Mob mob) {
        var level=c.level();
        var data=ResidentRoutineData.get(level);
        var id=SettlementService.identity(level,c.town(),npc);
        // A move during rest gets a fresh route budget. Preserve any ongoing duty, delivery or lunch.
        var old=data.observation(npc);
        if (old!=null && old.phase().activity()==ResidentRoutinePolicy.Activity.REST) {
            if (old.target()!=null && BlockPos.of(old.target()).equals(mob.getNavigation().getTargetPos())
                    && !WarehouseVisit.pending(level,npc) && !LandDevelopment.pending(level,npc)
                    && !CourierJob.active(level,npc) && !MunicipalLunch.pending(level,npc))
                EasyNpcBridge.stopRoutine(id,level,BlockPos.of(old.target()));
            data.forget(npc);
        }
    }

    /** Probe both directions with the real mob's abilities, without taking over its active navigation. */
    static int commute(ServerLevel level,Mob mob,BlockPos room,@Nullable BlockPos door,BlockPos work) {
        int distance=ResidentRoutinePolicy.get().maxRouteDistance;
        if (!(mob.getNavigation() instanceof GroundPathNavigation ground)
                || room.distSqr(work)>distance*distance)
            throw new IllegalArgumentException("Проверьте расстояние и доступ к работе · "+work.toShortString());
        var region=region(level,room,work);
        var outward=path(region,mob,room,work,distance);
        require(allowed(level,outward,door,null,ground.canPassDoors()),
                "Нет пути от койки до работы · "+work.toShortString());
        var back=path(region,mob,work,room,distance);
        require(allowed(level,back,door,null,ground.canPassDoors()),
                "Нет обратного пути от работы до койки · "+work.toShortString());
        return outward.getNodeCount()+back.getNodeCount()-2;
    }

    private static PathNavigationRegion region(ServerLevel level,BlockPos start,BlockPos end) {
        // The region takes loaded chunks only. Its margin lets the route detour around local obstacles.
        return new PathNavigationRegion(level,BlockPos.min(start,end).offset(-12,-12,-12),
                BlockPos.max(start,end).offset(12,12,12));
    }

    private static @Nullable Path path(PathNavigationRegion region,Mob mob,BlockPos start,BlockPos end,int distance) {
        var evaluator=new WalkNodeEvaluator() {
            @Override public Node getStart() { return getStartNode(start); }
        };
        evaluator.setCanPassDoors(true);
        return new PathFinder(evaluator,2048).findPath(region,mob,Set.of(end),distance,0,1.0f);
    }

    /** The old bed may already be released. Allow exit only when starting inside a house of this town. */
    static @Nullable HomePlan homeAtStart(Territory land,UUID destination,BlockPos start) {
        var source=land.at(start);
        if (source==null || source.id().equals(destination) || source.state()!=Territory.State.ACTIVE) return null;
        var current=land.parcel(destination);
        if (!source.owner().equals(current.owner()) || !source.town().equals(current.town())) return null;
        var plan=land.home(source.id());
        if (plan==null) return null;
        var delta=start.subtract(plan.door());
        var front=plan.front();
        int depth=-delta.getX()*front.getStepX()-delta.getZ()*front.getStepZ();
        int side=delta.getX()*front.getStepZ()-delta.getZ()*front.getStepX();
        return delta.getY()>=0 && delta.getY()<=1 && (depth==0 && side==0
                || depth>=1 && depth<=3 && Math.abs(side)<=1)?plan:null;
    }

    /** Easy NPC can disable even open doors. Grant the destination and an occupied starting room only. */
    static @Nullable Path pathTo(ServerLevel level,GroundPathNavigation nav,BlockPos bed,BlockPos target,int distance) {
        var id=booking(level,bed);
        if (id==null) return nav.createPath(target,0,distance);
        var land=Territory.get(level);
        var plan=land.home(id);
        if (!plan.head().equals(bed) || land.parcel(id).state()!=Territory.State.ACTIVE) return null;
        boolean pass=nav.canPassDoors(),unlock=nav.canOpenDoors();
        try {
            nav.setCanOpenDoors(false);
            nav.setCanPassDoors(true);
            var path=nav.createPath(target,0,distance);
            if (path==null || path.getNodeCount()==0) return null;
            var source=homeAtStart(land,id,path.getNodePos(0));
            return allowed(level,path,plan.door(),source==null?null:source.door(),pass)?path:null;
        } finally {
            nav.setCanPassDoors(pass);
            nav.setCanOpenDoors(unlock);
        }
    }

    private static boolean allowed(ServerLevel level,@Nullable Path path,@Nullable BlockPos door,@Nullable BlockPos exit,
                                   boolean otherDoors) {
        if (path==null || !path.canReach()) return false;
        for (int i=0;i<path.getNodeCount();i++) {
            var p=path.getNodePos(i);
            if (!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p)) return false;
            var state=level.getBlockState(p);
            if (state.getBlock() instanceof DoorBlock
                    && (!state.getValue(DoorBlock.OPEN) || !otherDoors && !p.equals(door) && !p.equals(exit))) return false;
        }
        return true;
    }
}
