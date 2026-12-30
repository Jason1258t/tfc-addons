package frontier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-authoritative settlement: housing, hire, daily wage accounting from the physical treasury, departure. No production. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SettlementService {
    private static final Logger LOG=LoggerFactory.getLogger("frontier");
    static final ResourceLocation APPLICANT=ResourceLocation.parse("frontier:easy_npc/preset/guest_job_seeker.npc.snbt");
    private static final int PAYROLL_PER_SECOND=8,APPLICANT_PLAYER_RADIUS=64;
    /** Session-only cursors and cadences: nothing is simulated while the level is closed. */
    private static final Map<String,Integer> PAYROLL_CURSOR=new HashMap<>(),ATTRACTION_CURSOR=new HashMap<>(),EVIDENCE_CURSOR=new HashMap<>();
    private static final Set<String> EVIDENCE_CHECKED=new HashSet<>();
    public record Context(ServerLevel level,ServerPlayer actor,FactoriaCoreBlockEntity core,SettlementRoster roster,SettlementRoster.Town town){}
    private SettlementService(){}
    public static Context context(ServerPlayer actor,BlockPos pos,boolean progression){
        if(actor.isSpectator()||!(actor.level() instanceof ServerLevel level)||!level.hasChunkAt(pos)||actor.distanceToSqr(Vec3.atCenterOf(pos))>64d*64d||!(level.getBlockEntity(pos) instanceof FactoriaCoreBlockEntity core)||core.owner()==null||!core.canManage(actor))throw new IllegalArgumentException("settlement requires nearby owner/operator and actual core");
        var roster=SettlementRoster.get(level);
        if ((progression || roster.town(pos.asLong())==null) && !hiringOpen(core))
            throw new IllegalArgumentException("Нужна действующая фактория с площадью. Для старого павильона требуется 200 сделок.");
        var town=roster.ensure(pos.asLong(),core.owner());
        return new Context(level,actor,core,roster,town);
    }

    /** Settlement access is independent of offer tiers for a verified post. Never fall back on past sales for a damaged post. */
    static boolean hiringOpen(FactoriaCoreBlockEntity core) {
        if (core.marketZone()==null || !core.isFormed()) return false;
        return core.postLayout()==null ? MarketRules.tradeLevel(core.turnover())>=3 : core.isActivePost();
    }

    public static BlockPos bedHead(ServerLevel level,BlockPos pos){
        if(!level.hasChunkAt(pos))throw new IllegalArgumentException("bed chunk not loaded");var state=level.getBlockState(pos);
        if(!(state.getBlock() instanceof BedBlock))throw new IllegalArgumentException("not a bed");Direction facing=state.getValue(BedBlock.FACING);
        BlockPos head=state.getValue(BedBlock.PART)==BedPart.HEAD?pos:pos.relative(facing);
        BlockPos foot=head.relative(facing.getOpposite());if(!level.hasChunkAt(head)||!level.hasChunkAt(foot))throw new IllegalArgumentException("bed chunks not loaded");
        var h=level.getBlockState(head);var f=level.getBlockState(foot);if(!h.is(state.getBlock())||!f.is(state.getBlock())||h.getValue(BedBlock.PART)!=BedPart.HEAD||f.getValue(BedBlock.PART)!=BedPart.FOOT||h.getValue(BedBlock.FACING)!=facing||f.getValue(BedBlock.FACING)!=facing)throw new IllegalArgumentException("incomplete bed");return head.immutable();
    }
    public static void registerHome(Context c,BlockPos pos){
        var head=bedHead(c.level,pos);
        HomeResidence.validateBed(c,head);
        c.roster.addHome(c.town,head.asLong());
    }
    public static void removeHome(Context c,BlockPos pos){ // broken registered head may be removed explicitly by its exact coordinate
        long key=c.town.homes().contains(pos.asLong())?pos.asLong():bedHead(c.level,pos).asLong();c.roster.removeHome(c.town,key);
    }
    /** New claims must not strand a delivery. Existing contracts keep their payroll rules. */
    private static boolean checkAssignment(ServerLevel level,BlockPos pos,boolean keeper) {
        if (CourierJob.book(level).occupied(pos))
            throw new IllegalStateException("Сначала завершите доставку или верните груз");
        boolean canopy=WarehouseSupply.at(level,pos)!=null;
        if (canopy && !keeper)
            throw new IllegalArgumentException("Под принятым навесом можно назначить только кладовщика или курьера");
        return canopy;
    }

    private static void verifyRecruitment(ServerLevel level,SettlementRoster.Town town,SettlementRoster.Vacancy v,
                                          @Nullable ServerPlayer actor) {
        var work=BlockPos.of(v.work());
        HomeResidence.recruitment(level,town,v,actor);
        if ("builder".equals(v.role()) && CourierJob.book(level).occupied(work)) {
            HomeReceiving.recruit(level,town,v,actor);
            return;
        }
        if (!checkAssignment(level,work,PrivatePayroll.logistics(v.role()))) return;
        // Automatic applicants may be triggered by a passer-by. Only the owner can prove access.
        if (actor==null) actor=level.getServer().getPlayerList().getPlayer(town.owner());
        if (actor==null || actor.level()!=level || !actor.isAlive() || !actor.mayBuild() || actor.isSpectator())
            throw new IllegalArgumentException("Для проверки склада нужен владелец с правом строительства");
        WarehouseSupply.connected(actor,town.id(),work);
    }

    static long replacementBalance(Context c,BlockPos pos) {
        checkAssignment(c.level,pos,false);
        return balance(c.level(),c.actor(),pos);
    }
    public static void bindTreasury(Context c,BlockPos pos){
        if (!java.util.Objects.equals(c.town.treasury(),pos.asLong())) checkAssignment(c.level,pos,false);
        long value=balance(c.level(),c.actor(),pos);if(value<SettlementRoster.required(c.town.vacancies().size()))throw new IllegalArgumentException("insufficient physical funds for existing vacancies");
        var j=SettlementJournal.get(c.level());
        var town=c.town();
        if (java.util.Objects.equals(town.treasury(),pos.asLong())) return;
        if (Territory.get(c.level()).holds(town.id())) throw new IllegalStateException("Сначала завершите освоение земли");
        if (j.book.held(town.core()) || town.treasury()!=null && !checkEvidence(c.level(),town,false))
            throw new IllegalArgumentException("verify previous treasury before moving");
        var target=readProof(c.level(),pos,town.core());
        Long old=town.treasury();
        j.evidence(town).validateTarget(j.book,pos.asLong(),target);
        j.atomic(()->{
            j.roster.treasury(town,pos.asLong());
            j.evidence(town).rebind(old,target);
            j.book.rebind(town.core());
        });
    }
    public static long balance(Context c){return c.town().treasury()==null?0:balance(c.level(),c.actor(),BlockPos.of(c.town().treasury()));}
    private static long balance(ServerLevel level,@Nullable ServerPlayer actor,BlockPos pos){
        ChestBlockEntity chest=treasury(level,actor,pos);if(chest==null)throw new IllegalArgumentException("requires loaded single unlocked initialized chest");
        long value=0;long[] counts=coinCounts(chest);for(int i=0;i<counts.length;i++)value+=counts[i]*PayrollPlan.VALUES[i];return value;
    }
    /** Bound payroll chest: loaded, single, initialized, unlocked. Null means unknown or unusable; nothing is loaded, changed or consumed then. */
    private static @Nullable ChestBlockEntity treasury(ServerLevel level,@Nullable ServerPlayer actor,BlockPos pos){
        var chest=singleChest(level,actor,pos);
        return chest!=null && !PrivateEmployment.marked(chest) && !chest.getPersistentData().contains(SettlementImmigration.OWNER) ? chest : null;
    }
    private static @Nullable ChestBlockEntity singleChest(ServerLevel level,@Nullable ServerPlayer actor,BlockPos pos){
        if(!level.hasChunkAt(pos))return null;var state=level.getBlockState(pos);
        if(!(state.getBlock() instanceof ChestBlock)||state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE||!(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)||chest.getLootTable()!=null||chest.components().has(DataComponents.LOCK)||(actor!=null&&!chest.canOpen(actor)))return null;
        return chest;
    }
    /** Only untouched coin stacks count: renamed or otherwise changed coins and non-coin items are never taken. */
    private static int denomination(ItemStack stack){if(stack.isEmpty()||!stack.getComponentsPatch().isEmpty())return -1;return PayrollPlan.denomination(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());}
    private static long[] coinCounts(ChestBlockEntity chest){long[] counts=new long[PayrollPlan.VALUES.length];for(int i=0;i<chest.getContainerSize();i++){int d=denomination(chest.getItem(i));if(d>=0)counts[d]+=chest.getItem(i).getCount();}return counts;}
    private record Removal(int slot,int denomination,int count){}
    private static List<Removal> removals(ChestBlockEntity chest,int[] plan){int[] left=plan.clone();List<Removal> out=new ArrayList<>();for(int i=0;i<chest.getContainerSize();i++){ItemStack stack=chest.getItem(i);int d=denomination(stack);if(d<0)continue;int count=Math.min(left[d],stack.getCount());if(count>0){left[d]-=count;out.add(new Removal(i,d,count));}}return out;}
    public static SettlementRoster.Vacancy vacancy(Context c,String role,BlockPos bed,BlockPos work){
        boolean warehouse=PrivatePayroll.logistics(role);
        checkAssignment(c.level,work,warehouse);
        if (warehouse) TerritoryGuard.workplace(c,work);
        if ("builder".equals(role)) {
            if (!Territory.get(c.level).inside(c.town.id(),work))
                throw new IllegalArgumentException("Рабочий сундук строителя нужен в поселении");
            TerritoryGuard.storage(c.actor,c.town.id(),work,false);
        }
        if ("cook".equals(role) && (!c.level.hasChunkAt(work)
                || !"tfc:pot".equals(BuiltInRegistries.BLOCK.getKey(c.level.getBlockState(work).getBlock()).toString())))
            throw new IllegalArgumentException("Для повара нужен установленный котелок TFC.");
        if(!c.level.hasChunkAt(work)||c.level.getBlockEntity(work) instanceof ChestBlockEntity chest && PrivateEmployment.marked(chest)||c.level.getBlockState(work).isAir()||c.level.getBlockState(work).getBlock() instanceof BedBlock)throw new IllegalArgumentException("real workplace block required");
        var spot=bedHead(c.level,bed);
        HomeResidence.validateBed(c,spot);
        var block=BuiltInRegistries.BLOCK.getKey(c.level.getBlockState(work).getBlock()).toString();
        var funds=balance(c);
        if (!warehouse) return c.roster.addVacancy(c.town,role,spot.asLong(),work.asLong(),block,funds);
        var land=Territory.get(c.level);
        if (land.chest(c.town.id(),c.actor.getUUID(),work,false)!=null)
            return c.roster.addVacancy(c.town,role,spot.asLong(),work.asLong(),block,funds);
        var reservation=land.reserve(c.town.id(),c.actor.getUUID(),Territory.Kind.STORAGE,List.of(work.below(),work,work.above()));
        SettlementRoster.Vacancy v=null;
        try {
            v=c.roster.addVacancy(c.town,role,spot.asLong(),work.asLong(),block,funds);
            land.activate(reservation,c.actor.getUUID());
            return v;
        } catch (IllegalArgumentException | IllegalStateException ex) {
            if (v!=null) c.roster.closeVacancy(c.town,v.id());
            land.cancelUnstarted(reservation,c.actor.getUUID());
            throw ex;
        }
    }
    public static void closeVacancy(Context c,UUID id) {
        var job=c.town.vacancy(id);
        if (job!=null && "builder".equals(job.role()))
            HomeBuild.checkVacancyRelease(Territory.get(c.level),c.town.id(),id);
        c.roster.closeVacancy(c.town,id);
    }

    private static SettlementRoster.Vacancy verifyVacancy(Context c,UUID id){var v=c.town.vacancy(id);if(v==null)throw new IllegalArgumentException("unknown vacancy");verifyAnchors(c.level,v);if(balance(c)<SettlementRoster.required(c.town.vacancies().size()))throw new IllegalArgumentException("insufficient physical treasury");return v;}
    static boolean available(ServerLevel level,SettlementRoster.Vacancy v) {
        return validBed(level,v) && validWork(level,v);
    }
    private static void verifyAnchors(ServerLevel level,SettlementRoster.Vacancy vacancy){
        if(!validBed(level,vacancy))throw new IllegalArgumentException("registered bed head unavailable");
        if(!validWork(level,vacancy))throw new IllegalArgumentException("workplace no longer exists");
    }
    private static boolean validWork(ServerLevel level,SettlementRoster.Vacancy v){var p=BlockPos.of(v.work());return level.hasChunkAt(p)&&BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString().equals(v.workBlock());}
    private static boolean validBed(ServerLevel level,SettlementRoster.Vacancy v){BlockPos bed=BlockPos.of(v.bed());if(!level.hasChunkAt(bed))return false;var state=level.getBlockState(bed);if(!(state.getBlock() instanceof BedBlock)||!level.hasChunkAt(bed.relative(state.getValue(BedBlock.FACING).getOpposite())))return false;try{return bedHead(level,bed).equals(bed);}catch(IllegalArgumentException broken){return false;}}
    static BlockPos access(ServerLevel level,BlockPos bed){
        for(Direction d:Direction.Plane.HORIZONTAL){BlockPos p=bed.relative(d);if(level.hasChunkAt(p)&&level.getBlockState(p).isAir()&&level.getBlockState(p.above()).isAir()&&level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP)&&level.getEntitiesOfClass(LivingEntity.class,new AABB(p).inflate(0.2)).isEmpty())return p;}
        throw new IllegalArgumentException("bed has no safe nearby spawn/access cell");
    }
    private static boolean nearbyPlayer(ServerLevel level,BlockPos core,int range){for(var player:level.players())if(!player.isSpectator()&&player.distanceToSqr(Vec3.atCenterOf(core))<=(double)range*range)return true;return false;}
    static VisitorIdentity identity(ServerLevel level,SettlementRoster.Town town,UUID npc){return new VisitorIdentity(npc,town.owner(),level.dimension().location().toString(),BlockPos.of(town.core()));}
    static long day(ServerLevel level){return Math.floorDiv(level.getDayTime(),24000L);}
    private static final ResourceLocation FARMER=ResourceLocation.parse("frontier:easy_npc/preset/guest_traveler.npc.snbt");

    private static void authorizeFarm(Context c,BlockPos bed,BlockPos work,boolean progression) {
        var current=context(c.actor,BlockPos.of(c.town.core()),progression);
        if (current.town!=c.town || current.roster!=c.roster || current.level!=c.level
                || !c.actor.getUUID().equals(c.town.owner()) || !c.actor.mayBuild()
                || !c.level.getWorldBorder().isWithinBounds(bed) || !c.level.getWorldBorder().isWithinBounds(work)
                || !c.level.mayInteract(c.actor,bed) || !c.level.mayInteract(c.actor,work))
            throw new IllegalArgumentException("требуется согласие владельца с доступом к кровати и участку");
    }

    static ChestBlockEntity farmChest(ServerLevel level,BlockPos pos,@Nullable ServerPlayer actor) {
        var chest=singleChest(level,actor,pos);
        if (chest==null || !level.getBlockState(pos).is(Blocks.CHEST) || ChestBlock.isChestBlockedAt(level,pos)
                // Read the live lock without serializing every supply (including perishable vessel contents).
                || chest.collectComponents().has(DataComponents.LOCK))
            throw new IllegalArgumentException("нужен доступный одиночный minecraft:chest");
        return chest;
    }

    /** Explicit consent. The chest is stamped only here, after the UUID and both claims are durable. */
    public static UUID approveFarm(Context c,BlockPos bed,BlockPos work) {
        BlockPos head=bedHead(c.level,bed);
        authorizeFarm(c,head,work,true);
        HomeResidence.validateBed(c,head);
        var chest=farmChest(c.level,work,c.actor);
        SettlementImmigration.requireEmpty(chest.isEmpty() && !PrivateEmployment.marked(chest),chest.getPersistentData());
        UUID npc=UUID.randomUUID();
        if (!EasyNpcBridge.fresh(identity(c.level,c.town,npc),c.level))
            throw new IllegalArgumentException("не подтверждён свободный UUID фермера");
        c.roster.approveFarm(c.town,npc,head.asLong(),work.asLong(),"minecraft:chest",c.level.getGameTime());
        SettlementImmigration.stamp(chest.getPersistentData(),npc);
        chest.setChanged();
        return npc;
    }

    public static void cancelFarm(Context c,UUID npc) {
        var p=c.town.settler(npc);
        if (p==null || p.stage()!=SettlementResidency.Stage.APPROVED)
            throw new IllegalArgumentException("отменить можно только до начала переезда");
        BlockPos work=BlockPos.of(p.work());
        authorizeFarm(c,BlockPos.of(p.bed()),work,false);
        if (!c.level.hasChunkAt(work)) throw new IllegalArgumentException("участок не загружен");
        if (c.level.getBlockEntity(work) instanceof ChestBlockEntity chest
                && SettlementImmigration.owns(chest.getPersistentData(),npc)) {
            farmChest(c.level,work,c.actor);
            if (!chest.isEmpty()) throw new IllegalArgumentException("рабочий сундук уже содержит вещи");
            chest.getPersistentData().remove(SettlementImmigration.OWNER);
            chest.setChanged();
        }
        c.roster.cancelFarm(c.town,npc);
    }

    private static void verifyFarm(ServerLevel level,SettlementRoster.Town town,SettlementResidency.Person p) {
        BlockPos core=BlockPos.of(town.core()),bed=BlockPos.of(p.bed()),work=BlockPos.of(p.work());
        if (!level.hasChunkAt(core) || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !town.owner().equals(be.owner()) || !hiringOpen(be))
            throw new IllegalArgumentException("нет действующего рынка");
        if (!level.getWorldBorder().isWithinBounds(bed) || !level.getWorldBorder().isWithinBounds(work)
                || !bedHead(level,bed).equals(bed) || level.getBlockState(bed).getValue(BedBlock.OCCUPIED))
            throw new IllegalArgumentException("жильё недоступно");
        if (!SettlementImmigration.owns(farmChest(level,work,null).getPersistentData(),p.npc()))
            throw new IllegalArgumentException("на сундуке нет метки этого хозяйства");
    }

    private static BlockPos farmCell(ServerLevel level,SettlementRoster.Town town,SettlementResidency.Person p) {
        verifyFarm(level,town,p);
        HomeResidence.arrival(level,town,BlockPos.of(p.bed()));
        access(level,BlockPos.of(p.bed()));
        BlockPos cell=access(level,BlockPos.of(p.work()));
        if (!level.getWorldBorder().isWithinBounds(cell)
                || !EasyNpcBridge.fresh(identity(level,town,p.npc()),level)
                || level.getServer().getResourceManager().getResource(FARMER).isEmpty())
            throw new IllegalArgumentException("нет безопасного места или не подтверждён новый житель");
        return cell;
    }

    private static void immigrate(ServerLevel level,SettlementRoster roster,SettlementRoster.Town town) {
        var p=town.immigration.next(town);
        if (p==null) return;
        var id=identity(level,town,p.npc());
        try {
            town.immigration.observe(roster,town,p,level.getGameTime(),new SettlementImmigration.Arrival() {
                private BlockPos cell;
                public boolean ready() {
                    try {
                        cell=farmCell(level,town,p);
                        return true;
                    } catch (IllegalArgumentException wait) { return false; }
                }
                public void spawn() {
                    EasyNpcBridge.spawn(FARMER,level,Vec3.atBottomCenterOf(cell),id);
                }
                public boolean confirmed() {
                    try { verifyFarm(level,town,p); } catch (IllegalArgumentException wait) { return false; }
                    var found=EasyNpcBridge.find(p.npc(),level);
                    if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(id,level,found.handle())) return false;
                    var entity=EasyNpcBridge.entity(found.handle());
                    if (entity==null || entity.isRemoved() || !entity.isAlive() || !entity.getUUID().equals(p.npc())) return false;
                    entity.setCustomName(Component.literal("Самостоятельный фермер"));
                    ResidentClothes.wear(entity,"farmer");
                    return true;
                }
            });
        } catch (IllegalStateException failure) {
            LOG.warn("Settlement arrival {} paused: {}",p.npc(),failure.toString());
        }
    }

    private static String farmStatus(Context c) {
        StringBuilder text=new StringBuilder();
        for (var p:c.town.settlers()) {
            text.append("\n").append(p.form()).append(" ").append(p.profession()).append(" ").append(p.npc())
                .append(" · кровать ").append(BlockPos.of(p.bed()).toShortString())
                .append(" · участок ").append(BlockPos.of(p.work()).toShortString()).append(" · ").append(p.stage());
            if (p.form()!=SettlementResidency.Form.INDEPENDENT) continue;
            try {
                if (p.stage()==SettlementResidency.Stage.APPROVED) {
                    farmCell(c.level,c.town,p);
                    text.append(" · условия подходят, наблюдение");
                } else {
                    verifyFarm(c.level,c.town,p);
                    if (p.stage()==SettlementResidency.Stage.ARRIVING)
                        text.append(" · ждём подтверждения UUID, повторного спавна нет");
                }
            } catch (IllegalArgumentException wait) { text.append(" · ").append(wait.getMessage()); }
        }
        return text.toString();
    }

    public static UUID invite(Context c,UUID vacancy){
        verifyVacancy(c,vacancy);
        return invite(c.level(),c.roster(),c.town(),vacancy,c.actor());
    }
    /** The one applicant path for the owner command and for automatic attraction. */
    static UUID invite(ServerLevel level,SettlementRoster roster,SettlementRoster.Town town,UUID vacancy) {
        return invite(level,roster,town,vacancy,null);
    }
    private static UUID invite(ServerLevel level,SettlementRoster roster,SettlementRoster.Town town,UUID vacancy,
                               @Nullable ServerPlayer actor){
        var v=town.vacancy(vacancy);if(v==null)throw new IllegalArgumentException("unknown vacancy");
        if(!EasyNpcBridge.availability().available()||level.getServer().getResourceManager().getResource(APPLICANT).isEmpty())throw new IllegalArgumentException("exact Easy NPC applicant unavailable");
        if(roster.inhabitant(town,vacancy)!=null)throw new IllegalArgumentException("vacancy already occupied");
        long funds=town.treasury()==null?0:balance(level,null,BlockPos.of(town.treasury()));if(funds<SettlementRoster.required(town.vacancies().size()))throw new IllegalArgumentException("insufficient physical treasury");
        verifyAnchors(level,v);
        verifyRecruitment(level,town,v,actor);
        BlockPos cell=access(level,BlockPos.of(v.bed()));
        UUID uuid=UUID.randomUUID();var id=identity(level,town,uuid);if(roster.knownNpc(uuid)||!EasyNpcBridge.fresh(id,level))throw new IllegalArgumentException("cannot prove fresh applicant identity");
        roster.reserve(town,vacancy,uuid,funds,level.getGameTime());
        var npc=EasyNpcBridge.spawn(APPLICANT,level,Vec3.atBottomCenterOf(cell),id);
        if(npc.isEmpty()) throw new IllegalArgumentException("applicant spawn not confirmed; reservation held "+uuid);
        roster.transition(town,uuid,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);return uuid;
    }
    public static void hire(Context c,UUID npc){
        var r=c.town.resident(npc);if(r==null||r.phase()!=SettlementRoster.Phase.INVITED)throw new IllegalArgumentException("real invited applicant required");var v=verifyVacancy(c,r.vacancy());
        verifyRecruitment(c.level,c.town,v,c.actor);
        var id=identity(c.level,c.town,npc);var found=EasyNpcBridge.find(npc,c.level);if(!found.ok()||found.handle()==null||!EasyNpcBridge.owned(id,c.level,found.handle()))throw new IllegalArgumentException("applicant identity not confirmed");
        HomeResidence.hire(c,v,found.handle());
        // A failed ledger admission must leave an applicant, never an unpaid HIRED record.
        var j=SettlementJournal.get(c.level());
        if (!checkEvidence(c.level,c.town,false)) throw new IllegalStateException("payroll held or treasury unavailable");
        j.atomic(()->{
            j.book.open(c.town.core(),npc,day(c.level));
            c.roster.transition(c.town,npc,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
        });
        ResidentClothes.wear(EasyNpcBridge.entity(found.handle()),v.role());
    }
    public static void move(Context c,UUID vacancy,BlockPos bed){
        var head=bedHead(c.level,bed);
        if(!c.town.homes().contains(head.asLong()))throw new IllegalArgumentException("destination not registered/free");
        var booking=HomeResidence.booking(c.level,head);
        if (booking!=null) {
            var r=c.roster.inhabitant(c.town,vacancy);
            if (r==null) throw new IllegalArgumentException("Для переезда в дом выберите работника");
            HomeResidence.move(c.actor,BlockPos.of(c.town.core()),booking,r.npc());
        } else moveToRoom(c,vacancy,head);
    }
    /** Existing municipal contract, one checkpoint for the new head and both reservations. */
    static void moveToRoom(Context c,UUID vacancy,BlockPos head) {
        var v=c.town.vacancy(vacancy);
        if(v==null)throw new IllegalArgumentException("Нужна действующая вакансия");
        if(v.bed()==head.asLong())return;
        var journal=SettlementJournal.get(c.level);
        journal.book.mutable();
        c.roster.checkHome(c.town,head.asLong());
        if(c.town.homes().contains(head.asLong())&&!c.town.freeHome(head.asLong()))
            throw new IllegalArgumentException("Койка уже занята");
        var r=c.roster.inhabitant(c.town,vacancy);
        if(r!=null && (r.phase()==SettlementRoster.Phase.PENDING||r.phase()==SettlementRoster.Phase.RETIRING
                || !EasyNpcBridge.changeHome(identity(c.level,c.town,r.npc()),c.level(),access(c.level,head))))
            throw new IllegalArgumentException("Работник не подтвердил переезд");
        journal.atomic(()->{
            c.roster.addHome(c.town,head.asLong());
            c.roster.move(c.town,vacancy,head.asLong());
        });
    }
    public static boolean dismiss(Context c,UUID npc) {
        var r=c.town.resident(npc);
        if (r==null) throw new IllegalArgumentException("unknown resident");
        if (SettlementPayroll.get(c.level).held(c.town.core())) throw new IllegalStateException("payroll held");
        SettlementPayroll.get(c.level).wallet(npc).lunches().requireDismissal();
        if (LandDevelopment.pending(c.level,npc)) throw new IllegalStateException("Землемер ещё выполняет заказ");
        if (HomeBuild.assigned(c.level,npc)) throw new IllegalStateException("Дождитесь сдачи дома строителем");
        if (WarehouseVisit.pending(c.level,npc)) throw new IllegalStateException("Строитель ещё принимает склад");
        if (c.town.vacancy(r.vacancy()).role().equals("cheesemaker")
                && (MilkRun.busy(c.level,npc) || CheeseJob.get(c.level).quarantined() || CheeseJob.active(c.level,npc)!=null))
            throw new IllegalStateException("Дождитесь приёмки партии сыроваром.");
        if (c.town.vacancy(r.vacancy()).role().equals("cheesemaker") && !CellarJob.get(c.level).idle(npc))
            throw new IllegalStateException("Завершите партию в погребе, отзовите заказы на порции и установите запас 0.");
        if (c.town.vacancy(r.vacancy()).role().equals("husbandry")
                && (DairyJob.get(c.level).quarantined() || DairyJob.active(c.level,npc)!=null))
            throw new IllegalStateException("Дождитесь возврата ведра животноводом.");
        if (c.town.vacancy(r.vacancy()).role().equals("husbandry")
                && (DairyPens.get(c.level).quarantined() || DairyPens.get(c.level).assigned(npc)))
            throw new IllegalStateException("Сначала остановите автодойку загона в книге.");
        if (c.town.vacancy(r.vacancy()).role().equals("cook")) {
            if (KitchenPurchase.locked(c.level,npc)) throw new IllegalStateException("Сначала завершите закупку кухни.");
            if (KitchenJob.pending(c.level,npc)) throw new IllegalStateException("Сначала завершите заказ на кухне.");
            MealClaims.requireCookDismissal(c.level,c.town,npc);
        }
        if (PrivatePayroll.logistics(c.town.vacancy(r.vacancy()).role()) && CourierJob.pending(c.level,npc))
            throw new IllegalStateException("Сначала завершите доставку или верните груз.");
        if (r.phase()!=SettlementRoster.Phase.RETIRING) leaving(c.level,c.town,r,SettlementPayroll.Reason.DISMISSED);
        return retire(c.level,c.roster,c.town,npc);
    }
    private static boolean retire(ServerLevel level,SettlementRoster roster,SettlementRoster.Town town,UUID npc) {
        var j=SettlementJournal.get(level);
        if (j.book.held(town.core()) || !EasyNpcBridge.availability().available()
                || !EasyNpcBridge.retire(identity(level,town,npc),level)) return false;
        j.atomic(()->{
            roster.release(town,npc);
            j.book.releaseOne(town.core(),npc);
        });
        CellarJob.get(level).retired(npc);
        return true;
    }
    private static void leaving(ServerLevel level,SettlementRoster.Town town,SettlementRoster.Resident r,SettlementPayroll.Reason reason) {
        var j=SettlementJournal.get(level);
        if (j.book.held(town.core())) return;
        j.atomic(()->{
            j.book.reason(town.core(),r.npc(),reason);
            j.roster.transition(town,r.npc(),r.phase(),SettlementRoster.Phase.RETIRING);
        });
    }
    @SubscribeEvent public static void reconcile(LevelTickEvent.Post event){
        if(!(event.getLevel() instanceof ServerLevel level)||level.getGameTime()%20!=0)return;var roster=SettlementRoster.get(level);if(roster.quarantined()||!EasyNpcBridge.availability().available())return;var entry=roster.next();if(entry==null)return;var town=entry.town();var r=entry.resident();
        if(r.phase()==SettlementRoster.Phase.RETIRING){retire(level,roster,town,r.npc());return;}
        if(r.phase()==SettlementRoster.Phase.PENDING){var found=EasyNpcBridge.find(r.npc(),level);if(found.ok()&&found.handle()!=null&&EasyNpcBridge.owned(identity(level,town,r.npc()),level,found.handle()))roster.transition(town,r.npc(),r.phase(),SettlementRoster.Phase.INVITED);return;}
        if(r.phase()==SettlementRoster.Phase.INVITED&&level.getGameTime()-r.invitedAt()>=SettlementRoles.get().applicantWaitTicks){roster.transition(town,r.npc(),r.phase(),SettlementRoster.Phase.RETIRING);return;} // nobody hired the applicant within one game day
        var pos=BlockPos.of(town.core());if(!level.hasChunkAt(pos))return;
        if(!(level.getBlockEntity(pos) instanceof FactoriaCoreBlockEntity core)||!town.owner().equals(core.owner())){leaving(level,town,r,SettlementPayroll.Reason.CORE_CHANGED);return;}
        var v=town.vacancy(r.vacancy());if(v==null)return;var bed=BlockPos.of(v.bed());if(!level.hasChunkAt(bed))return;
        var bedState=level.getBlockState(bed); if(bedState.getBlock() instanceof BedBlock && !level.hasChunkAt(bed.relative(bedState.getValue(BedBlock.FACING).getOpposite())))return;
        boolean valid;try{valid=bedHead(level,bed).equals(bed);}catch(IllegalArgumentException ex){valid=false;}
        if(valid){if(r.missingSince()!=-1)roster.missing(town,r.npc(),-1);}else if(r.missingSince()<0)roster.missing(town,r.npc(),level.getGameTime());else if(level.getGameTime()-r.missingSince()>=SettlementRoles.get().homeGraceTicks){leaving(level,town,r,SettlementPayroll.Reason.NO_HOME);}
    }
    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity().level() instanceof ServerLevel level)) return;
        var roster=SettlementRoster.get(level);
        if (roster.quarantined()) return;
        UUID npc=event.getEntity().getUUID();
        var town=roster.townOf(npc);
        if (town==null) return;
        // Kitchen couriers also carry paid orders. Only a municipal death closes municipal payroll.
        var employee=town.resident(npc);
        var mailJob=MailRescue.carrierJob(town,npc);
        if (employee==null && mailJob==null || employee!=null && employee.phase()==SettlementRoster.Phase.RETIRING) return;
        var found=EasyNpcBridge.find(npc,level);
        if (found.ok() && found.handle()!=null && EasyNpcBridge.owned(identity(level,town,npc),level,found.handle())) {
            if (EasyNpcBridge.entity(found.handle())!=event.getEntity()) return;
            if (mailJob!=null) MailRescue.death(level,event.getEntity(),event.getSource(),mailJob);
            if (employee!=null) leaving(level,town,employee,SettlementPayroll.Reason.DIED);
        }
    }

    /** Once per game day per hired resident, while the whole settlement is loaded and confirmed; one day is never settled twice. */
    @SubscribeEvent public static void payroll(LevelTickEvent.Post event){
        if(!(event.getLevel() instanceof ServerLevel level)||level.getGameTime()%20!=0)return;
        var roster=SettlementRoster.get(level);var payroll=SettlementPayroll.get(level);if(roster.quarantined()||payroll.quarantined()||!EasyNpcBridge.availability().available())return;
        String dimension=level.dimension().location().toString();List<SettlementRoster.Town> towns=roster.towns();
        if(!towns.isEmpty()){int townCursor=Math.floorMod(EVIDENCE_CURSOR.getOrDefault(dimension,0),towns.size());EVIDENCE_CURSOR.put(dimension,(townCursor+1)%towns.size());checkEvidence(level,towns.get(townCursor),false);}
        List<SettlementRoster.Entry> hired=new ArrayList<>();for(var t:towns)for(var r:t.residents())if(r.phase()==SettlementRoster.Phase.HIRED)hired.add(new SettlementRoster.Entry(t,r));
        if(hired.isEmpty())return;long today=day(level);int cursor=Math.floorMod(PAYROLL_CURSOR.getOrDefault(dimension,0),hired.size());
        for(int i=0;i<Math.min(PAYROLL_PER_SECOND,hired.size());i++){var entry=hired.get((cursor+i)%hired.size());try{settle(level,roster,payroll,entry.town(),entry.resident(),today);}catch(RuntimeException failure){LOG.warn("Resident {} wage day {} held: {}",entry.resident().npc(),today,failure.toString());}}
        PAYROLL_CURSOR.put(dimension,(cursor+Math.min(PAYROLL_PER_SECOND,hired.size()))%hired.size());
    }
    private static void settle(ServerLevel level,SettlementRoster roster,SettlementPayroll payroll,SettlementRoster.Town town,SettlementRoster.Resident resident,long today){
        UUID npc=resident.npc();
        var j=payroll.journal;
        if (payroll.held(town.core()) || town.treasury()==null) return;
        var account=payroll.account(npc);
        if (account==null) return; // imported as a group only after checking legacy evidence
        if(account.core()!=town.core()||account.status()!=SettlementPayroll.Status.OPEN||account.reason()!=SettlementPayroll.Reason.NONE){
            j.evidence(town).hold(j,"договор не соответствует счёту");return;
        }
        if(today<=account.settledDay())return;
        var v=town.vacancy(resident.vacancy());if(v==null||!SettlementRoles.get().contains(v.role())||!validBed(level,v)||!validWork(level,v))return;
        BlockPos core=BlockPos.of(town.core());if(!level.hasChunkAt(core)||!(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)||!town.owner().equals(be.owner()))return;
        var found=EasyNpcBridge.find(npc,level);var id=identity(level,town,npc);
        if(!found.ok()||found.handle()==null||!EasyNpcBridge.owned(id,level,found.handle())||!(EasyNpcBridge.entity(found.handle()) instanceof LivingEntity living)||!living.isAlive()||living.isRemoved())return;
        BlockPos treasuryPos=BlockPos.of(town.treasury());ChestBlockEntity chest=treasury(level,null,treasuryPos);if(chest==null)return;
        if (!checkEvidence(level,town,false)) return;
        var roles=SettlementRoles.get();
        long wage=roles.dailyWageSpur,due=account.due(wage);
        if (due==0) {
            // The first wage is already in the worker's wallet. Keep the last physical receipt intact.
            j.atomic(()->payroll.settle(town.core(),npc,today,wage,roles.maxUnpaidDays,0L));
            return;
        }
        int[] plan=PayrollPlan.plan(due,coinCounts(chest));
        if (plan==null) {
            j.atomic(()->{
                var result=payroll.settle(town.core(),npc,today,wage,roles.maxUnpaidDays,null);
                if (result==SettlementPayroll.Outcome.LEAVE)
                    roster.transition(town,npc,SettlementRoster.Phase.HIRED,SettlementRoster.Phase.RETIRING);
            });
            var after=payroll.account(npc);
            notify(level,town,Component.translatable(after.reason()==SettlementPayroll.Reason.LEFT_UNPAID
                    ?"frontier.payroll.left":"frontier.payroll.unpaid",npc,after.owed()));
            return;
        }
        debit(level,town,resident,today,due,chest,plan,false);
        notify(level,town,Component.translatable("frontier.payroll.paid",npc,due));
    }

    static void debitAdvance(Context c,SettlementRoster.Resident resident,int amount) {
        var level=c.level();
        var town=c.town();
        if (town.treasury()==null) throw new IllegalStateException("Нет казны");
        var pos=BlockPos.of(town.treasury());
        var chest=treasury(level,c.actor(),pos);
        if (chest==null || !PayrollReceipts.loaded(level,pos) || ChestBlock.isChestBlockedAt(level,pos)
                || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(c.actor(),pos)
                || !CourierAccess.permitted(level,c.actor(),new BlockPos[]{pos}))
            throw new IllegalStateException("Нет доступа к казне");
        if (!checkEvidence(level,town,false)) throw new IllegalStateException("Требуется сверка казны");
        int[] plan=PayrollPlan.plan(amount,coinCounts(chest));
        if (plan==null) throw new IllegalArgumentException("В казне нет точной суммы без сдачи");
        debit(level,town,resident,day(level),amount,chest,plan,true);
    }

    private static void debit(ServerLevel level,SettlementRoster.Town town,SettlementRoster.Resident resident,
                              long today,long due,ChestBlockEntity chest,int[] plan,boolean advance) {
        var j=SettlementJournal.get(level);
        var treasuryPos=BlockPos.of(town.treasury());
        List<Removal> edits=removals(chest,plan);
        int[] slots=new int[edits.size()*4];
        int i=0;
        for (Removal r:edits) {
            slots[i++]=r.slot();
            slots[i++]=r.denomination();
            slots[i++]=chest.getItem(r.slot()).getCount();
            slots[i++]=r.count();
        }
        var intent=new PayrollEvidence.Intent(resident.npc(),resident.vacancy(),today,level.getGameTime(),due,slots,advance);
        j.evidence(town).pay(j,intent,()->{
            for (Removal r:edits) chest.getItem(r.slot()).shrink(r.count());
            chest.setChanged();
        },tag->PayrollReceipts.write(level,treasuryPos,town.core(),tag));
    }

    private static CompoundTag readProof(ServerLevel level,BlockPos pos,long core) {
        var tag=TreasuryReceipts.read(PayrollReceipts.read(level,pos),core);
        if (tag!=null && tag.isEmpty()) throw new IllegalArgumentException("empty treasury receipt");
        return tag==null ? new CompoundTag() : tag;
    }

    static boolean checkEvidence(ServerLevel level,SettlementRoster.Town town,boolean manual) {
        var j=SettlementJournal.get(level);
        long core=town.core();
        if (town.treasury()==null || j.book.quarantined() || j.book.frozen(core) && !manual) return false;
        BlockPos pos=BlockPos.of(town.treasury());
        if (treasury(level,null,pos)==null) return false;
        var evidence=j.evidence(town);
        if (!j.consistent(town)) return evidence.hold(j,"реестр и открытые счета расходятся");
        try {
            if (!evidence.checkPrevious(j,key->{
                BlockPos prior=BlockPos.of(key);
                return PayrollReceipts.loaded(level,prior) ? readProof(level,prior,core) : null;
            })) return false;
            if (!evidence.check(j,readProof(level,pos,core),manual)) return false;
        } catch (IllegalArgumentException | NullPointerException malformed) {
            return evidence.hold(j,"повреждена квитанция кассы");
        }
        if (!j.book.hasBook(core)) j.importLegacy(town,day(level));
        EVIDENCE_CHECKED.add(level.dimension().location()+"|"+core);
        return true;
    }
    private static void notify(ServerLevel level,SettlementRoster.Town town,Component message){ServerPlayer owner=level.getServer().getPlayerList().getPlayer(town.owner());if(owner!=null)owner.displayClientMessage(message,false);}

    /** A funded free vacancy attracts one applicant while the owner's market is formed and a player is near; the user still hires. */
    @SubscribeEvent public static void attraction(LevelTickEvent.Post event){
        if(!(event.getLevel() instanceof ServerLevel level)||level.getGameTime()%20!=0)return;
        var roster=SettlementRoster.get(level);if(roster.quarantined()||SettlementPayroll.get(level).quarantined()||!EasyNpcBridge.availability().available())return;
        List<SettlementRoster.Town> towns=roster.towns();if(towns.isEmpty())return;String dimension=level.dimension().location().toString();
        int cursor=Math.floorMod(ATTRACTION_CURSOR.getOrDefault(dimension,0),towns.size());ATTRACTION_CURSOR.put(dimension,(cursor+1)%towns.size());
        immigrate(level,roster,towns.get(cursor));
        if (!roster.quarantined()) attract(level,roster,towns.get(cursor));
    }
    private static void attract(ServerLevel level,SettlementRoster roster,SettlementRoster.Town town){
        BlockPos core=BlockPos.of(town.core());
        if (!level.hasChunkAt(core) || !(level.getBlockEntity(core) instanceof FactoriaCoreBlockEntity be)
                || !town.owner().equals(be.owner()) || !nearbyPlayer(level,core,APPLICANT_PLAYER_RADIUS)
                || !hiringOpen(be)) return;
        var vacancies=town.vacancies();long now=level.getGameTime();int interval=SettlementRoles.get().applicantIntervalTicks;
        for(var v:vacancies){
            if(roster.inhabitant(town,v.id())!=null)continue;
            if(!town.applicantDue(v.id(),now,interval,()->level.random.nextInt(interval)))continue;
            try{invite(level,roster,town,v.id());}catch(IllegalArgumentException|IllegalStateException notReady){/* every condition is checked again on the next cadence */}
            return; // at most one applicant attempt per settlement per second
        }
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload event){
        if(!(event.getLevel() instanceof ServerLevel level))return;String dimension=level.dimension().location().toString();
        PAYROLL_CURSOR.remove(dimension);ATTRACTION_CURSOR.remove(dimension);EVIDENCE_CURSOR.remove(dimension);EVIDENCE_CHECKED.removeIf(key->key.startsWith(dimension+"|"));
    }
    public static String status(Context c){long funds;try{funds=balance(c);}catch(IllegalArgumentException missing){funds=-1;}StringBuilder b=new StringBuilder("Housing "+c.town.homes().size()+", vacancies "+c.town.vacancies().size()+", treasury "+funds+" spur / required "+SettlementRoster.required(c.town.vacancies().size())+"; municipal wage "+SettlementRoles.get().dailyWageSpur+" spur per game day is debited from the treasury as exact coins; no production.");for(var v:c.town.vacancies()){var r=c.roster.inhabitant(c.town,v.id());b.append("\n").append(v.id()).append(" ").append(v.role()).append(" bed ").append(BlockPos.of(v.bed()).toShortString()).append(" workplace ").append(validWork(c.level,v)?"present":"unavailable").append(" — ").append(r==null?"open":r.phase()+" "+r.npc()+(r.missingSince()>=0?" NO_HOME":""));}return b.append(farmStatus(c)).toString();}
    public static String payrollStatus(Context c){
        var payroll=SettlementPayroll.get(c.level());long today=day(c.level());
        if (payroll.quarantined()) return "Книга заблокирована. Восстановите согласованную копию мира.";
        StringBuilder b=new StringBuilder("Payroll day "+today+", paid "+payroll.paidTotal(c.town().core())+" spur, written off "+payroll.writtenOff(c.town().core())+(payroll.held(c.town().core())?", HELD "+payroll.journal.evidence(c.town).detail():"")+(c.town().treasury()==null?"":", receipt "+(EVIDENCE_CHECKED.contains(c.level().dimension().location()+"|"+c.town().core())?"checked":"unchecked")));
        for(var a:payroll.accounts(c.town().core()))b.append("\n").append(a.npc()).append(" ").append(a.status()==SettlementPayroll.Status.OPEN?"day "+a.settledDay()+" "+(a.settledDay()<today?"unsettled":"settled")+" unpaid streak "+a.streak()+" owed "+a.owed():"closed "+a.reason()).append(" paid ").append(a.paidTotal()).append(" unpaid ").append(a.unpaidTotal());
        return b.toString();
    }
    /** An explicit request can release a hold only after restoring matching evidence. */
    public static String resolvePayroll(Context c) {
        var j=SettlementJournal.get(c.level());
        if (!j.book.frozen(c.town.core())) throw new IllegalArgumentException("payroll is not held");
        if (!EasyNpcBridge.availability().available() || !checkEvidence(c.level,c.town,true))
            throw new IllegalArgumentException("HELD "+j.evidence(c.town).detail());
        return "Квитанция подтверждена. Блокировка снята.";
    }
}
