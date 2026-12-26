package frontier;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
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

/** Server-authoritative command-facing workflow; no offline production or unbacked salary. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class SettlementService {
    private static final ResourceLocation APPLICANT=ResourceLocation.parse("frontier:easy_npc/preset/guest_job_seeker.npc.snbt");
    public record Context(ServerLevel level,ServerPlayer actor,FactoriaCoreBlockEntity core,SettlementRoster roster,SettlementRoster.Town town){}
    private SettlementService(){}
    public static Context context(ServerPlayer actor,BlockPos pos,boolean progression){
        if(actor.isSpectator()||!(actor.level() instanceof ServerLevel level)||!level.hasChunkAt(pos)||actor.distanceToSqr(Vec3.atCenterOf(pos))>64d*64d||!(level.getBlockEntity(pos) instanceof FactoriaCoreBlockEntity core)||core.owner()==null||!core.canManage(actor))throw new IllegalArgumentException("settlement requires nearby owner/operator and actual core");
        if((progression||SettlementRoster.get(level).town(pos.asLong())==null)&&(!core.isFormed()||core.marketZone()==null||MarketRules.tradeLevel(core.turnover())<3))throw new IllegalArgumentException("requires formed market at 200 completed deals");
        var roster=SettlementRoster.get(level);var town=roster.ensure(pos.asLong(),core.owner());return new Context(level,actor,core,roster,town);
    }
    public static BlockPos bedHead(ServerLevel level,BlockPos pos){
        if(!level.hasChunkAt(pos))throw new IllegalArgumentException("bed chunk not loaded");var state=level.getBlockState(pos);
        if(!(state.getBlock() instanceof BedBlock))throw new IllegalArgumentException("not a bed");Direction facing=state.getValue(BedBlock.FACING);
        BlockPos head=state.getValue(BedBlock.PART)==BedPart.HEAD?pos:pos.relative(facing);
        BlockPos foot=head.relative(facing.getOpposite());if(!level.hasChunkAt(head)||!level.hasChunkAt(foot))throw new IllegalArgumentException("bed chunks not loaded");
        var h=level.getBlockState(head);var f=level.getBlockState(foot);if(!h.is(state.getBlock())||!f.is(state.getBlock())||h.getValue(BedBlock.PART)!=BedPart.HEAD||f.getValue(BedBlock.PART)!=BedPart.FOOT||h.getValue(BedBlock.FACING)!=facing||f.getValue(BedBlock.FACING)!=facing)throw new IllegalArgumentException("incomplete bed");return head.immutable();
    }
    public static void registerHome(Context c,BlockPos pos){c.roster.addHome(c.town,bedHead(c.level,pos).asLong());}
    public static void removeHome(Context c,BlockPos pos){ // broken registered head may be removed explicitly by its exact coordinate
        long key=c.town.homes().contains(pos.asLong())?pos.asLong():bedHead(c.level,pos).asLong();c.roster.removeHome(c.town,key);
    }
    public static void bindTreasury(Context c,BlockPos pos){long value=balanceAt(c.level,c.actor,pos);if(value<SettlementRoster.required(c.town.vacancies().size()))throw new IllegalArgumentException("insufficient physical funds for existing vacancies");c.roster.treasury(c.town,pos.asLong());}
    public static long balance(Context c){return c.town.treasury()==null?0:balanceAt(c.level,c.actor,BlockPos.of(c.town.treasury()));}
    private static long balanceAt(ServerLevel level,ServerPlayer actor,BlockPos pos){
        if(!level.hasChunkAt(pos)||!(level.getBlockState(pos).getBlock() instanceof ChestBlock)||level.getBlockState(pos).getValue(ChestBlock.TYPE)!=ChestType.SINGLE||!(level.getBlockEntity(pos) instanceof ChestBlockEntity chest)||chest.getLootTable()!=null||!chest.canOpen(actor))throw new IllegalArgumentException("requires loaded single unlocked initialized chest");
        long balance=0;for(int i=0;i<chest.getContainerSize();i++){ItemStack stack=chest.getItem(i);var id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();int value=switch(id){case "numismatics:spur"->1;case "numismatics:bevel"->8;case "numismatics:sprocket"->16;case "numismatics:cog"->64;case "numismatics:crown"->512;case "numismatics:sun"->4096;default->0;};balance+=(long)value*stack.getCount();}return balance;
    }
    public static SettlementRoster.Vacancy vacancy(Context c,String role,BlockPos bed,BlockPos work){
        if(!c.level.hasChunkAt(work)||c.level.getBlockState(work).isAir()||c.level.getBlockState(work).getBlock() instanceof BedBlock)throw new IllegalArgumentException("real workplace block required");return c.roster.addVacancy(c.town,role,bedHead(c.level,bed).asLong(),work.asLong(),BuiltInRegistries.BLOCK.getKey(c.level.getBlockState(work).getBlock()).toString(),balance(c));
    }
    private static SettlementRoster.Vacancy verifyVacancy(Context c,UUID id){var v=c.town.vacancy(id);if(v==null)throw new IllegalArgumentException("unknown vacancy");bedHead(c.level,BlockPos.of(v.bed()));if(!validWork(c.level,v))throw new IllegalArgumentException("workplace no longer exists");if(balance(c)<SettlementRoster.required(c.town.vacancies().size()))throw new IllegalArgumentException("insufficient physical treasury");return v;}
    private static boolean validWork(ServerLevel level,SettlementRoster.Vacancy v){var p=BlockPos.of(v.work());return level.hasChunkAt(p)&&BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString().equals(v.workBlock());}
    private static BlockPos access(ServerLevel level,BlockPos bed){
        for(Direction d:Direction.Plane.HORIZONTAL){BlockPos p=bed.relative(d);if(level.hasChunkAt(p)&&level.getBlockState(p).isAir()&&level.getBlockState(p.above()).isAir()&&level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP)&&level.getEntitiesOfClass(LivingEntity.class,new AABB(p).inflate(0.2)).isEmpty())return p;}
        throw new IllegalArgumentException("bed has no safe nearby spawn/access cell");
    }
    private static VisitorIdentity identity(ServerLevel level,SettlementRoster.Town town,UUID npc){return new VisitorIdentity(npc,town.owner(),level.dimension().location().toString(),BlockPos.of(town.core()));}
    public static UUID invite(Context c,UUID vacancy){
        var v=verifyVacancy(c,vacancy);if(!EasyNpcBridge.availability().available()||c.level.getServer().getResourceManager().getResource(APPLICANT).isEmpty())throw new IllegalArgumentException("exact Easy NPC applicant unavailable");
        if(c.roster.inhabitant(c.town,vacancy)!=null)throw new IllegalArgumentException("vacancy already occupied");BlockPos cell=access(c.level,BlockPos.of(v.bed()));
        UUID uuid=UUID.randomUUID();var id=identity(c.level,c.town,uuid);if(c.roster.knownNpc(uuid)||!EasyNpcBridge.fresh(id,c.level))throw new IllegalArgumentException("cannot prove fresh applicant identity");
        c.roster.reserve(c.town,vacancy,uuid,balance(c),c.level.getGameTime());
        var npc=EasyNpcBridge.spawn(APPLICANT,c.level,Vec3.atBottomCenterOf(cell),id);
        if(npc.isEmpty()) { c.roster.transition(c.town,uuid,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.RETIRING);if(EasyNpcBridge.fresh(id,c.level))c.roster.release(c.town,uuid);throw new IllegalArgumentException("applicant spawn not confirmed; unknown effects held for safe recovery"); }
        c.roster.transition(c.town,uuid,SettlementRoster.Phase.PENDING,SettlementRoster.Phase.INVITED);return uuid;
    }
    public static void hire(Context c,UUID npc){
        var r=c.town.resident(npc);if(r==null||r.phase()!=SettlementRoster.Phase.INVITED)throw new IllegalArgumentException("real invited applicant required");var v=verifyVacancy(c,r.vacancy());
        var id=identity(c.level,c.town,npc);var found=EasyNpcBridge.find(npc,c.level);if(!found.ok()||found.handle()==null||!EasyNpcBridge.owned(id,c.level,found.handle()))throw new IllegalArgumentException("applicant identity not confirmed");
        c.roster.transition(c.town,npc,SettlementRoster.Phase.INVITED,SettlementRoster.Phase.HIRED);
    }
    public static void move(Context c,UUID vacancy,BlockPos bed){
        var head=bedHead(c.level,bed);var v=c.town.vacancy(vacancy);if(v==null||!c.town.homes().contains(head.asLong())||c.town.vacancies().stream().anyMatch(x->!x.id().equals(vacancy)&&x.bed()==head.asLong()))throw new IllegalArgumentException("destination not registered/free");
        if(v.bed()==head.asLong())return;
        var r=c.roster.inhabitant(c.town,vacancy);if(r!=null){if(r.phase()==SettlementRoster.Phase.PENDING||r.phase()==SettlementRoster.Phase.RETIRING||!EasyNpcBridge.changeHome(identity(c.level,c.town,r.npc()),c.level,access(c.level,head)))throw new IllegalArgumentException("resident home change not confirmed");}
        c.roster.move(c.town,vacancy,head.asLong());
    }
    public static boolean dismiss(Context c,UUID npc){var r=c.town.resident(npc);if(r==null)throw new IllegalArgumentException("unknown resident");if(r.phase()!=SettlementRoster.Phase.RETIRING)c.roster.transition(c.town,npc,r.phase(),SettlementRoster.Phase.RETIRING);return retire(c.level,c.roster,c.town,npc);}
    private static boolean retire(ServerLevel level,SettlementRoster roster,SettlementRoster.Town town,UUID npc){if(!EasyNpcBridge.availability().available()||!EasyNpcBridge.retire(identity(level,town,npc),level))return false;roster.release(town,npc);return true;}
    @SubscribeEvent public static void reconcile(LevelTickEvent.Post event){
        if(!(event.getLevel() instanceof ServerLevel level)||level.getGameTime()%20!=0)return;var roster=SettlementRoster.get(level);if(roster.quarantined()||!EasyNpcBridge.availability().available())return;var entry=roster.next();if(entry==null)return;var town=entry.town();var r=entry.resident();
        if(r.phase()==SettlementRoster.Phase.RETIRING){retire(level,roster,town,r.npc());return;}
        if(r.phase()==SettlementRoster.Phase.PENDING){var found=EasyNpcBridge.find(r.npc(),level);if(found.ok()&&found.handle()!=null&&EasyNpcBridge.owned(identity(level,town,r.npc()),level,found.handle()))roster.transition(town,r.npc(),r.phase(),SettlementRoster.Phase.INVITED);return;}
        var pos=BlockPos.of(town.core());if(!level.hasChunkAt(pos))return;
        if(!(level.getBlockEntity(pos) instanceof FactoriaCoreBlockEntity core)||!town.owner().equals(core.owner())){roster.transition(town,r.npc(),r.phase(),SettlementRoster.Phase.RETIRING);return;}
        var v=town.vacancy(r.vacancy());if(v==null)return;var bed=BlockPos.of(v.bed());if(!level.hasChunkAt(bed))return;
        var bedState=level.getBlockState(bed); if(bedState.getBlock() instanceof BedBlock && !level.hasChunkAt(bed.relative(bedState.getValue(BedBlock.FACING).getOpposite())))return;
        boolean valid;try{valid=bedHead(level,bed).equals(bed);}catch(IllegalArgumentException ex){valid=false;}
        if(valid){if(r.missingSince()!=-1)roster.missing(town,r.npc(),-1);}else if(r.missingSince()<0)roster.missing(town,r.npc(),level.getGameTime());else if(level.getGameTime()-r.missingSince()>=SettlementRoles.get().homeGraceTicks)roster.transition(town,r.npc(),r.phase(),SettlementRoster.Phase.RETIRING);
    }
    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.LOWEST) public static void death(LivingDeathEvent event){if(event.isCanceled()||!(event.getEntity().level() instanceof ServerLevel level))return;var roster=SettlementRoster.get(level);if(roster.quarantined())return;UUID npc=event.getEntity().getUUID();for(var t:roster.towns()){var r=t.resident(npc);if(r==null||r.phase()==SettlementRoster.Phase.RETIRING)continue;var found=EasyNpcBridge.find(npc,level);if(found.ok()&&found.handle()!=null&&EasyNpcBridge.owned(identity(level,t,npc),level,found.handle()))roster.transition(t,npc,r.phase(),SettlementRoster.Phase.RETIRING);return;}}
    public static String status(Context c){long funds;try{funds=balance(c);}catch(IllegalArgumentException missing){funds=-1;}StringBuilder b=new StringBuilder("Housing "+c.town.homes().size()+", vacancies "+c.town.vacancies().size()+", treasury "+funds+" spur / required "+SettlementRoster.required(c.town.vacancies().size())+"; wage is funding gate only; no automatic payout or production.");for(var v:c.town.vacancies()){var r=c.roster.inhabitant(c.town,v.id());b.append("\n").append(v.id()).append(" ").append(v.role()).append(" bed ").append(BlockPos.of(v.bed()).toShortString()).append(" workplace ").append(validWork(c.level,v)?"present":"unavailable").append(" — ").append(r==null?"open":r.phase()+" "+r.npc()+(r.missingSince()>=0?" NO_HOME":""));}return b.toString();}
}
