package frontier;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

/** Dimension-local authoritative roster. NPC ownership and wage gate are checked by SettlementService. */
public final class SettlementRoster extends SavedData {
    public static final int MAX_TOWNS=64, MAX_HOMES=16, MAX_VACANCIES=16;
    private static final SavedData.Factory<SettlementRoster> FACTORY=new SavedData.Factory<>(SettlementRoster::new,SettlementRoster::load);
    private final Map<Long,Town> towns=new LinkedHashMap<>();
    private boolean quarantined;
    private int cursor;
    public enum Phase { PENDING, INVITED, HIRED, RETIRING }
    public record Vacancy(UUID id,String role,long bed,long work,String workBlock){}
    public record Resident(UUID npc,UUID vacancy,Phase phase,long missingSince,long invitedAt){}
    public static final class Town {
        final long core; final UUID owner;
        @Nullable Long treasury;
        final Set<Long> homes=new LinkedHashSet<>();
        final Map<UUID,Vacancy> vacancies=new LinkedHashMap<>();
        final Map<UUID,Resident> residents=new LinkedHashMap<>();
        // Transient like the original timer, scoped to this town and discarded with the vacancy.
        private final Map<UUID,Long> nextAttempt=new HashMap<>();
        public boolean applicantDue(UUID vacancy,long now,int interval,java.util.function.IntSupplier jitter){
            if(!vacancies.containsKey(vacancy))return false;
            long due=nextAttempt.computeIfAbsent(vacancy,id->now+100+jitter.getAsInt());
            if(now<due)return false;
            nextAttempt.put(vacancy,now+interval);
            return true;
        }
        Town(long core,UUID owner){this.core=core;this.owner=owner;}
        public long core(){return core;} public UUID owner(){return owner;} public Long treasury(){return treasury;}
        public Set<Long> homes(){return Set.copyOf(homes);} public List<Vacancy> vacancies(){return List.copyOf(vacancies.values());}
        public List<Resident> residents(){return List.copyOf(residents.values());}
        public Vacancy vacancy(UUID id){return vacancies.get(id);} public Resident resident(UUID id){return residents.get(id);}
    }
    public static SettlementRoster get(ServerLevel level){return level.getDataStorage().computeIfAbsent(FACTORY,"frontier_settlement_roster");}
    public boolean quarantined(){return quarantined;}
    public Town town(long core){return towns.get(core);}
    public List<Town> towns(){return List.copyOf(towns.values());}
    public Town ensure(long core,UUID owner){
        mutable(); Objects.requireNonNull(owner); Town town=towns.get(core);
        if(town!=null){if(!town.owner.equals(owner))throw new IllegalArgumentException("settlement owner mismatch");return town;}
        if(claimed(core))throw new IllegalArgumentException("core position already claimed");
        if(towns.size()>=MAX_TOWNS)throw new IllegalArgumentException("dimension settlement limit");
        town=new Town(core,owner);towns.put(core,town);setDirty();return town;
    }
    public void addHome(Town t,long bed){mutable();own(t);near(t.core,bed);if(t.homes.contains(bed))return;if(claimed(bed)||t.homes.size()>=MAX_HOMES)throw new IllegalArgumentException("bed already claimed or capacity reached");t.homes.add(bed);setDirty();}
    public void removeHome(Town t,long bed){mutable();own(t);if(t.vacancies.values().stream().anyMatch(v->v.bed==bed))throw new IllegalArgumentException("bed reserved by vacancy; move/close first");if(t.homes.remove(bed))setDirty();}
    public void treasury(Town t,long pos){mutable();own(t);near(t.core,pos);if(Objects.equals(t.treasury,pos))return;if(claimed(pos))throw new IllegalArgumentException("treasury position already claimed");t.treasury=pos;setDirty();}
    public Vacancy addVacancy(Town t,String role,long bed,long work,String workBlock,long balance){
        mutable();own(t);near(t.core,work);if(!SettlementRoles.get().contains(role)||net.minecraft.resources.ResourceLocation.tryParse(workBlock)==null)throw new IllegalArgumentException("unknown role/workplace");
        if(!t.homes.contains(bed)||t.vacancies.values().stream().anyMatch(v->v.bed==bed)||claimed(work)||t.vacancies.size()>=MAX_VACANCIES)throw new IllegalArgumentException("no free bed/workplace");
        if(t.treasury==null||balance<required(t.vacancies.size()+1))throw new IllegalArgumentException("insufficient physical treasury for all vacancies");
        Vacancy v=new Vacancy(UUID.randomUUID(),role,bed,work,workBlock);t.vacancies.put(v.id,v);setDirty();return v;
    }
    public void closeVacancy(Town t,UUID id){mutable();own(t);if(inhabitant(t,id)!=null)throw new IllegalArgumentException("dismiss applicant/resident first");if(t.vacancies.remove(id)!=null){t.nextAttempt.remove(id);setDirty();}}
    public Resident inhabitant(Town t,UUID vacancy){return t.residents.values().stream().filter(r->r.vacancy.equals(vacancy)).findFirst().orElse(null);}
    public Resident reserve(Town t,UUID vacancy,UUID npc,long balance,long now){
        mutable();own(t);if(!t.vacancies.containsKey(vacancy)||inhabitant(t,vacancy)!=null||knownNpc(npc)||balance<required(t.vacancies.size())||now<0)throw new IllegalArgumentException("vacancy occupied/unfunded or duplicate NPC");
        Resident r=new Resident(npc,vacancy,Phase.PENDING,-1,now);t.residents.put(npc,r);setDirty();return r;
    }
    public boolean knownNpc(UUID npc){return towns.values().stream().anyMatch(t->t.residents.containsKey(npc));}
    public void transition(Town t,UUID npc,Phase expected,Phase next){mutable();own(t);Resident r=t.residents.get(npc);if(r==null||r.phase!=expected||!((expected==Phase.PENDING&&next==Phase.INVITED)||(expected==Phase.INVITED&&next==Phase.HIRED)||next==Phase.RETIRING))throw new IllegalArgumentException("invalid resident transition");t.residents.put(npc,new Resident(npc,r.vacancy,next,r.missingSince,r.invitedAt));setDirty();}
    public void missing(Town t,UUID npc,long since){mutable();own(t);Resident r=t.residents.get(npc);if(r==null||since < -1)throw new IllegalArgumentException("resident missing");if(r.missingSince!=since){t.residents.put(npc,new Resident(npc,r.vacancy,r.phase,since,r.invitedAt));setDirty();}}
    public void release(Town t,UUID npc){mutable();own(t);Resident r=t.residents.get(npc);if(r==null)return;if(r.phase!=Phase.RETIRING)throw new IllegalArgumentException("release only confirmed retiring resident");t.residents.remove(npc);setDirty();}
    public void move(Town t,UUID vacancy,long target){mutable();own(t);Vacancy v=t.vacancies.get(vacancy);if(v==null||!t.homes.contains(target)||t.vacancies.values().stream().anyMatch(x->!x.id.equals(vacancy)&&x.bed==target))throw new IllegalArgumentException("destination bed not free");t.vacancies.put(vacancy,new Vacancy(v.id,v.role,target,v.work,v.workBlock));var r=inhabitant(t,vacancy);if(r!=null)missing(t,r.npc,-1);setDirty();}
    public static long required(int vacancies){return (long)SettlementRoles.get().dailyWageSpur*vacancies;}
    public record Entry(Town town,Resident resident){}
    public @Nullable Entry next(){List<Entry> entries=new ArrayList<>();for(Town t:towns.values())for(Resident r:t.residents.values())entries.add(new Entry(t,r));if(entries.isEmpty())return null;if(cursor>=entries.size())cursor=0;return entries.get(cursor++);}
    private void mutable(){if(quarantined)throw new IllegalStateException("settlement registry quarantined");}
    private void own(Town t){if(t==null||towns.get(t.core)!=t)throw new IllegalArgumentException("unknown settlement");}
    private boolean claimed(long pos){for(Town t:towns.values())if(t.core==pos||t.homes.contains(pos)||Objects.equals(t.treasury,pos)||t.vacancies.values().stream().anyMatch(v->v.work==pos))return true;return false;}
    private static void near(long core,long pos){BlockPos c=BlockPos.of(core),p=BlockPos.of(pos);if(Math.abs((long)c.getX()-p.getX())>64||Math.abs((long)c.getZ()-p.getZ())>64||Math.abs((long)c.getY()-p.getY())>32)throw new IllegalArgumentException("outside settlement range");}
    @Override public CompoundTag save(CompoundTag root,HolderLookup.Provider lookup){
        root.putBoolean("Quarantined",quarantined);ListTag all=new ListTag();
        for(Town t:towns.values()){CompoundTag row=new CompoundTag();row.putLong("Core",t.core);row.putUUID("Owner",t.owner);if(t.treasury!=null)row.putLong("Treasury",t.treasury);row.putLongArray("Homes",t.homes.stream().mapToLong(Long::longValue).toArray());ListTag vacancies=new ListTag();
            for(Vacancy v:t.vacancies.values()){CompoundTag n=new CompoundTag();n.putUUID("Id",v.id);n.putString("Role",v.role);n.putLong("Bed",v.bed);n.putLong("Work",v.work);n.putString("Block",v.workBlock);vacancies.add(n);}row.put("Vacancies",vacancies);ListTag residents=new ListTag();
            for(Resident r:t.residents.values()){CompoundTag n=new CompoundTag();n.putUUID("Npc",r.npc);n.putUUID("Vacancy",r.vacancy);n.putString("Phase",r.phase.name());n.putLong("MissingSince",r.missingSince);n.putLong("InvitedAt",r.invitedAt);residents.add(n);}row.put("Residents",residents);all.add(row);}
        root.put("Towns",all);return root;
    }
    public static SettlementRoster load(CompoundTag root,HolderLookup.Provider lookup){
        var out=new SettlementRoster();boolean bad=root.getBoolean("Quarantined");var all=root.getList("Towns",Tag.TAG_COMPOUND);if(all.size()>MAX_TOWNS)bad=true;
        for(int i=0;i<Math.min(all.size(),MAX_TOWNS);i++)try{var row=all.getCompound(i);if(!row.contains("Core",Tag.TAG_LONG)||!row.hasUUID("Owner"))throw new IllegalArgumentException();long core=row.getLong("Core");if(out.claimed(core))throw new IllegalArgumentException();Town t=out.ensure(core,row.getUUID("Owner"));if(row.contains("Treasury",Tag.TAG_LONG))out.treasury(t,row.getLong("Treasury"));long[] homes=row.getLongArray("Homes");if(homes.length>MAX_HOMES)throw new IllegalArgumentException();for(long h:homes)out.addHome(t,h);
            var vacancies=row.getList("Vacancies",Tag.TAG_COMPOUND);if(vacancies.size()>MAX_VACANCIES)throw new IllegalArgumentException();for(int j=0;j<vacancies.size();j++){var n=vacancies.getCompound(j);UUID id=n.getUUID("Id");String role=n.getString("Role"),block=n.getString("Block");long bed=n.getLong("Bed"),work=n.getLong("Work");near(core,work);if(!SettlementRoles.get().contains(role)||net.minecraft.resources.ResourceLocation.tryParse(block)==null||!t.homes.contains(bed)||out.claimed(work)||t.vacancies.values().stream().anyMatch(v->v.bed==bed)||t.vacancies.containsKey(id))throw new IllegalArgumentException();t.vacancies.put(id,new Vacancy(id,role,bed,work,block));}
            var rs=row.getList("Residents",Tag.TAG_COMPOUND);if(rs.size()>MAX_VACANCIES)throw new IllegalArgumentException();for(int j=0;j<rs.size();j++){var n=rs.getCompound(j);UUID npc=n.getUUID("Npc"),vac=n.getUUID("Vacancy");long missing=n.getLong("MissingSince"),at=n.getLong("InvitedAt");if(out.knownNpc(npc)||!t.vacancies.containsKey(vac)||out.inhabitant(t,vac)!=null||missing< -1||at<0)throw new IllegalArgumentException();t.residents.put(npc,new Resident(npc,vac,Phase.valueOf(n.getString("Phase")),missing,at));}
        }catch(RuntimeException malformed){bad=true;}
        out.quarantined=bad;out.setDirty(false);return out;
    }
}
