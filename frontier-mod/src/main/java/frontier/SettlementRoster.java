package frontier;
import java.util.*;
import frontier.PrivatePayroll.Account;
import frontier.PrivatePayroll.State;
import frontier.SettlementResidency.Form;
import frontier.SettlementResidency.Person;
import frontier.SettlementResidency.Stage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.Nullable;

/** Dimension-local authoritative roster. NPC ownership and wage gate are checked by SettlementService. */
public final class SettlementRoster extends SettlementData {
    // Admission policy and format bounds are intentionally independent.
    public static final int MAX_TOWNS=64, MAX_HOMES=32, MAX_VACANCIES=32;
    public static final int RECORD_LIMIT=64;
    private final Map<Long,Town> towns=new LinkedHashMap<>();
    private final Map<UUID,Town> byId=new HashMap<>(), byNpc=new HashMap<>();
    private final Set<Long> claims=new HashSet<>();
    private final Set<UUID> vacancyIds=new HashSet<>(), privatePayers=new HashSet<>();
    private int cursor;
    private final Set<UUID> contracts=new HashSet<>();
    // Only the first non-municipal reservation upgrades a C2 roster. Old readers reject schema 2.
    private boolean census;
    public enum Phase { PENDING, INVITED, HIRED, RETIRING }
    public record Vacancy(UUID id,String role,long bed,long work,String workBlock){}
    public record Resident(UUID npc,UUID vacancy,Phase phase,long missingSince,long invitedAt){}
    public static final class Town {
        private final long core; private final UUID owner, id;
        @Nullable private Long treasury;
        private final Set<Long> homes=new LinkedHashSet<>();
        private final Map<UUID,Vacancy> vacancies=new LinkedHashMap<>();
        private final Map<UUID,Resident> residents=new LinkedHashMap<>();
        private final Map<UUID,Person> settlers=new LinkedHashMap<>();
        final Map<UUID,Account> privateAccounts=new LinkedHashMap<>();
        final Map<UUID,CourierWalk> lunchWalks=new HashMap<>(); // Transient pathfinding only.
        final SettlementImmigration immigration=new SettlementImmigration();
        private final Map<Long,UUID> bedReservations=new HashMap<>();
        private final Map<UUID,UUID> occupants=new HashMap<>();
        // Transient like the original timer, scoped to this town and discarded with the vacancy.
        private final Map<UUID,Long> nextAttempt=new HashMap<>();
        public boolean applicantDue(UUID vacancy,long now,int interval,java.util.function.IntSupplier jitter){
            if(!vacancies.containsKey(vacancy))return false;
            long due=nextAttempt.computeIfAbsent(vacancy,id->now+100+jitter.getAsInt());
            if(now<due)return false;
            nextAttempt.put(vacancy,now+interval);
            return true;
        }
        private Town(long core,UUID owner,UUID id){this.core=core;this.owner=owner;this.id=id;}
        public UUID id(){return id;}
        public boolean freeHome(long bed){return homes.contains(bed)&&!bedReservations.containsKey(bed);}
        public long core(){return core;} public UUID owner(){return owner;} public Long treasury(){return treasury;}
        public Set<Long> homes(){return Set.copyOf(homes);} public List<Vacancy> vacancies(){return List.copyOf(vacancies.values());}
        /** Compatibility view for C2, routines and municipal work only. */
        public List<Resident> residents(){return List.copyOf(residents.values());}
        public @Nullable Person independent(UUID npc) {
            var p=settlers.get(npc);
            return p!=null && p.form()==Form.INDEPENDENT && p.stage()==Stage.SETTLED ? p : null;
        }
        public @Nullable Person residence(UUID npc) {
            var employee=resident(npc);
            if (employee!=null && employee.phase()==Phase.HIRED) return SettlementResidency.municipal(this,employee);
            var p=settlers.get(npc);
            var a=privateAccounts.get(npc);
            return p!=null && p.stage()==Stage.SETTLED && (a==null || a.state()==State.ACTIVE) ? p : null;
        }
        public List<Person> residences() {
            List<Person> all=new ArrayList<>();
            for (var r:residents.values()) if (r.phase()==Phase.HIRED) all.add(SettlementResidency.municipal(this,r));
            for (var p:settlers.values()) if (residence(p.npc())!=null) all.add(p);
            return List.copyOf(all);
        }
        public boolean municipal(UUID npc,UUID vacancy) {
            var r=resident(npc);
            return r!=null && r.phase()==Phase.HIRED && r.vacancy().equals(vacancy);
        }
        List<Person> settlers() { return List.copyOf(settlers.values()); }
        Person settler(UUID npc) { return settlers.get(npc); }
        public Vacancy vacancy(UUID id){return vacancies.get(id);} public Resident resident(UUID id){return residents.get(id);}
    }
    public static SettlementRoster get(ServerLevel level) {
        return SettlementJournal.get(level).roster;
    }
    static SettlementRoster disk(ServerLevel level) {
        return get(level, SettlementJournal.ROSTER, SettlementRoster::new,
            (tag, lookup) -> decode(tag, level.dimension().location().toString()));
    }
    public Town town(UUID id){return byId.get(id);}
    public Town townOf(UUID npc){return byNpc.get(npc);}
    public Town town(long core){return towns.get(core);}
    public List<Town> towns(){return List.copyOf(towns.values());}
    public Town ensure(long core,UUID owner){
        var proposed=proposal(core,owner);
        return establish(proposed);
    }
    /** A placement preview must not claim the book or consume a settlement slot. */
    Town proposal(long core,UUID owner){
        mutable(); Objects.requireNonNull(owner); Town town=towns.get(core);
        if(town!=null){if(!town.owner.equals(owner))throw new IllegalArgumentException("settlement owner mismatch");return town;}
        if(claimed(core))throw new IllegalArgumentException("core position already claimed");
        if(towns.size()>=MAX_TOWNS)throw new IllegalArgumentException("dimension settlement limit");
        return new Town(core,owner,UUID.randomUUID());
    }
    Town establish(Town t) {
        mutable();
        if (towns.get(t.core)==t) return t;
        if (towns.containsKey(t.core) || claimed(t.core) || towns.size()>=MAX_TOWNS)
            throw new IllegalArgumentException("Изменились права на место фактории");
        return register(t.core,t.owner,t.id);
    }
    private Town register(long core,UUID owner,UUID id) {
        if(byId.containsKey(id)||privatePayers.contains(id)||!claims.add(core))throw new IllegalArgumentException("duplicate town or anchor");
        Town t=new Town(core,owner,id);
        towns.put(core,t);
        byId.put(id,t);
        changed();
        return t;
    }
    /** Validate before asking the live NPC to change its home. This must not reserve a bed. */
    void checkHome(Town t,long bed) {
        mutable();own(t);
        if(t.homes.contains(bed))return;
        if(t.homes.size()>=MAX_HOMES)throw new IllegalArgumentException("Все места в списке жилья заняты");
        near(t.core,bed);
        if(claimed(bed))throw new IllegalArgumentException("Место уже закреплено за другим объектом");
    }
    public void addHome(Town t,long bed) {
        checkHome(t,bed);
        if(t.homes.contains(bed))return;
        registerHome(t,bed);
        changed();
    }
    private void registerHome(Town t,long bed) {
        near(t.core,bed);
        if(!claims.add(bed))throw new IllegalArgumentException("bed already claimed");
        t.homes.add(bed);
    }
    public void removeHome(Town t,long bed) {
        mutable();own(t);
        if(t.bedReservations.containsKey(bed))throw new IllegalArgumentException("bed reserved by a vacancy or household");
        if(t.homes.remove(bed)){claims.remove(bed);changed();}
    }
    public void treasury(Town t,long pos) {
        mutable();own(t);near(t.core,pos);
        if(Objects.equals(t.treasury,pos))return;
        if(!claims.add(pos))throw new IllegalArgumentException("treasury position already claimed");
        if(t.treasury!=null)claims.remove(t.treasury);
        t.treasury=pos;
        changed();
    }
    public Vacancy addVacancy(Town t,String role,long bed,long work,String workBlock,long balance) {
        mutable();own(t);
        if(t.vacancies.size()+t.settlers.size()>=MAX_VACANCIES)throw new IllegalArgumentException("vacancy capacity reached");
        if(t.treasury==null||balance<required(t.vacancies.size()+1))throw new IllegalArgumentException("insufficient physical treasury for all vacancies");
        Vacancy v=new Vacancy(UUID.randomUUID(),role,bed,work,workBlock);
        registerVacancy(t,v);
        changed();
        return v;
    }
    private void registerVacancy(Town t,Vacancy v) {
        near(t.core,v.work);
        if(t.treasury==null||!SettlementRoles.get().contains(v.role)||v.workBlock.isBlank()
                ||net.minecraft.resources.ResourceLocation.tryParse(v.workBlock)==null)
            throw new IllegalArgumentException("unknown role/workplace or missing treasury");
        if(!t.freeHome(v.bed)||claimed(v.work)||!vacancyIds.add(v.id))
            throw new IllegalArgumentException("duplicate vacancy, bed or workplace");
        claims.add(v.work);
        t.bedReservations.put(v.bed,v.id);
        t.vacancies.put(v.id,v);
    }
    public void closeVacancy(Town t,UUID id) {
        mutable();own(t);
        if(inhabitant(t,id)!=null)throw new IllegalArgumentException("dismiss applicant/resident first");
        Vacancy v=t.vacancies.remove(id);
        if(v!=null){
            vacancyIds.remove(id);
            claims.remove(v.work);
            t.bedReservations.remove(v.bed);
            t.nextAttempt.remove(id);
            changed();
        }
    }
    public Resident inhabitant(Town t,UUID vacancy){return t.residents.get(t.occupants.get(vacancy));}
    public Resident reserve(Town t,UUID vacancy,UUID npc,long balance,long now) {
        mutable();own(t);
        if(t.residents.size()>=MAX_VACANCIES||balance<required(t.vacancies.size()))
            throw new IllegalArgumentException("resident limit or unfunded vacancy");
        Resident r=new Resident(npc,vacancy,Phase.PENDING,-1,now);
        registerResident(t,r);
        changed();
        return r;
    }
    private void registerResident(Town t,Resident r) {
        if(r.npc==null||knownNpc(r.npc)||contracts.contains(r.npc)||privatePayers.contains(r.npc)||(journal!=null&&journal.book.used(r.npc))||!t.vacancies.containsKey(r.vacancy)||t.occupants.containsKey(r.vacancy)
                ||r.missingSince< -1||r.invitedAt<0)throw new IllegalArgumentException("invalid or duplicate resident");
        t.residents.put(r.npc,r);
        t.occupants.put(r.vacancy,r.npc);
        byNpc.put(r.npc,t);
    }
    /** The caller authorizes this exact plot. A durable reservation precedes any external import. */
    Person approveFarm(Town t,UUID npc,long bed,long work,String block,long tick) {
        return admit(t,new Person(npc,bed,work,block,tick,"farmer",Form.INDEPENDENT,Stage.APPROVED,null));
    }

    boolean privateId(UUID npc) { return contracts.contains(npc); }

    Account signPrivate(Town t,Person person) {
        var a=new Account(person,State.ARRIVING,person.since(),0,0,0);
        if (!a.employer().equals(t.owner) || t.privateAccounts.size()>=PrivatePayroll.LIMIT)
            throw new IllegalArgumentException("требуется владелец и место в частной книге");
        journal.atomic(()->{
            registerPrivate(t,person);
            registerAccount(t,a);
        });
        return a;
    }

    private void registerAccount(Town t,Account a) {
        if (!t.owner.equals(a.employer()) || a.employer().equals(a.npc()) || byId.containsKey(a.npc())
                || !contracts.add(a.npc())) throw new IllegalArgumentException("invalid private identity");
        if (a.state()==State.CLOSED) {
            near(t.core,a.cash());
            if (knownNpc(a.npc()) || a.retainsCash() && !claims.add(a.cash()))
                throw new IllegalArgumentException("conflicting closed contract");
        } else if (!a.person().equals(t.settler(a.npc())))
            throw new IllegalArgumentException("private contract without residence");
        t.privateAccounts.put(a.npc(),a);
    }

    Account updatePrivate(Town t,Account old,Account next) {
        mutable();
        own(t);
        if (old==next) return old;
        if (!old.person().equals(next.person()) || !t.privateAccounts.replace(old.npc(),old,next))
            throw new IllegalStateException("stale private account");
        if (old.state()!=State.CLOSED && next.state()==State.CLOSED) {
            t.settlers.remove(old.npc());
            t.bedReservations.remove(old.person().bed());
            byNpc.remove(old.npc());
            claims.remove(old.person().work());
        }
        if (old.retainsCash() && !next.retainsCash()) claims.remove(old.cash());
        changed();
        return next;
    }

    Person registerPrivate(Town t,Person person) {
        if (person.form()!=Form.PRIVATE) throw new IllegalArgumentException("private contract required");
        return admit(t,person);
    }

    private Person admit(Town t,Person person) {
        mutable();
        own(t);
        if (t.vacancies.size()+t.settlers.size()>=MAX_HOMES || journal!=null && journal.book.used(person.npc()))
            throw new IllegalArgumentException("occupied contract or housing limit");
        registerSettler(t,person);
        census=true;
        changed();
        return person;
    }

    private void registerSettler(Town t,Person p) {
        near(t.core,p.work());
        if (p.form()==Form.MUNICIPAL || knownNpc(p.npc()) || contracts.contains(p.npc()) || privatePayers.contains(p.npc())
                || !t.freeHome(p.bed()) || claimed(p.work()))
            throw new IllegalArgumentException("место, участок или житель уже заняты");
        if (p.form()==Form.PRIVATE) {
            long chest=p.contract().privateChest();
            near(t.core,chest);
            if (byId.containsKey(p.contract().employer()) || knownNpc(p.contract().employer())
                    || p.contract().employer().equals(p.npc())
                    || chest==p.work() || claimed(chest))
                throw new IllegalArgumentException("invalid private treasury");
            privatePayers.add(p.contract().employer());
            claims.add(chest);
        }
        claims.add(p.work());
        t.bedReservations.put(p.bed(),p.npc());
        t.settlers.put(p.npc(),p);
        byNpc.put(p.npc(),t);
    }

    /** Change only the job. A private residence and its pay history share one journal checkpoint. */
    void transferLogistics(Town t,Person expected,String role) {
        mutable();
        own(t);
        journal.book.mutable();
        if (!MailStaff.eligible(expected,t.owner) || !PrivatePayroll.logistics(role)
                || expected.profession().equals(role) || !expected.equals(t.residence(expected.npc()))
                || journal.book.held(t.core))
            throw new IllegalArgumentException("Проверьте договор и ведомость, затем обновите список курьеров");
        UUID npc=expected.npc();
        if (expected.form()==Form.MUNICIPAL) {
            var r=t.resident(npc);
            var v=t.vacancy(r.vacancy());
            var pay=journal.book.account(npc);
            if (r.missingSince()!=-1 || pay==null || pay.core()!=t.core || pay.status()!=SettlementPayroll.Status.OPEN
                    || pay.reason()!=SettlementPayroll.Reason.NONE || journal.book.wallet(npc).lunches().pending())
                throw new IllegalArgumentException("Проверьте присутствие работника, обед и ведомость");
            t.vacancies.put(v.id,new Vacancy(v.id,role,v.bed,v.work,v.workBlock));
        } else {
            var a=t.privateAccounts.get(npc);
            if (a==null || !expected.equals(a.person()) || a.lunches().pending())
                throw new IllegalArgumentException("Проверьте частный договор и дождитесь окончания обеда");
            var next=new Person(npc,expected.bed(),expected.work(),expected.workBlock(),expected.since(),
                    role,expected.form(),expected.stage(),expected.contract());
            var updated=new Account(next,a.state(),a.last(),a.worked(),a.paid(),a.owed(),a.lunches());
            t.settlers.put(npc,next);
            t.privateAccounts.put(npc,updated);
        }
        changed();
    }

    /** A settled household and the private account embed the same address. Publish both in one checkpoint. */
    void relocateSettler(Town t,Person expected,long bed,java.util.function.BooleanSupplier changeHome) {
        mutable();
        own(t);
        if (journal!=null) journal.book.mutable();
        UUID npc=expected.npc();
        if (expected.form()==Form.MUNICIPAL || t.residence(npc)!=expected
                || !npc.equals(t.bedReservations.get(expected.bed())) || !t.freeHome(bed))
            throw new IllegalArgumentException("Жилец или койка изменились. Спросите снова");
        var next=new Person(npc,bed,expected.work(),expected.workBlock(),expected.since(),
                expected.profession(),expected.form(),expected.stage(),expected.contract());
        var a=t.privateAccounts.get(npc);
        Account updated=null;
        if (expected.form()==Form.PRIVATE) {
            if (a==null || !a.person().equals(expected) || !a.available() || a.lunches().pending())
                throw new IllegalArgumentException("Дождитесь расчёта по частному договору и окончания обеда");
            updated=new Account(next,a.state(),a.last(),a.worked(),a.paid(),a.owed(),a.lunches());
        }
        // External NPC storage is outside the journal. Finish all fallible validation first.
        if (!changeHome.getAsBoolean()) throw new IllegalArgumentException("Житель не подтвердил новый адрес");
        t.bedReservations.remove(expected.bed());
        t.bedReservations.put(bed,npc);
        t.settlers.put(npc,next);
        if (updated!=null) t.privateAccounts.put(npc,updated);
        changed();
    }

    Person advance(Town t,Person expected,Stage next,long tick) {
        mutable();
        own(t);
        if (t.settler(expected.npc())!=expected) throw new IllegalStateException("stale farm admission");
        var updated=expected.advance(next,tick);
        t.settlers.put(updated.npc(),updated);
        changed();
        return updated;
    }

    void cancelFarm(Town t,UUID npc) {
        mutable();
        own(t);
        var p=t.settler(npc);
        if (p==null || p.stage()!=Stage.APPROVED) throw new IllegalArgumentException("отменить можно только до начала переезда");
        t.immigration.forget(npc);
        t.settlers.remove(npc);
        t.bedReservations.remove(p.bed());
        claims.remove(p.work());
        byNpc.remove(npc);
        changed();
    }

    public boolean knownNpc(UUID npc){return byNpc.containsKey(npc);}
    public void transition(Town t,UUID npc,Phase expected,Phase next){mutable();own(t);Resident r=t.residents.get(npc);if(r==null||r.phase!=expected||!((expected==Phase.PENDING&&next==Phase.INVITED)||(expected==Phase.INVITED&&next==Phase.HIRED)||next==Phase.RETIRING))throw new IllegalArgumentException("invalid resident transition");t.residents.put(npc,new Resident(npc,r.vacancy,next,r.missingSince,r.invitedAt));changed();}
    public void missing(Town t,UUID npc,long since){mutable();own(t);Resident r=t.residents.get(npc);if(r==null||since < -1)throw new IllegalArgumentException("resident missing");if(r.missingSince!=since){t.residents.put(npc,new Resident(npc,r.vacancy,r.phase,since,r.invitedAt));changed();}}
    public void release(Town t,UUID npc){mutable();own(t);Resident r=t.residents.get(npc);if(r==null)return;if(r.phase!=Phase.RETIRING)throw new IllegalArgumentException("release only confirmed retiring resident");t.residents.remove(npc);t.occupants.remove(r.vacancy);byNpc.remove(npc);changed();}
    public void move(Town t,UUID vacancy,long target) {
        mutable();own(t);
        Vacancy v=t.vacancies.get(vacancy);
        if(v==null||v.bed!=target&&!t.freeHome(target))throw new IllegalArgumentException("destination bed not free");
        t.bedReservations.remove(v.bed);
        t.bedReservations.put(target,v.id);
        t.vacancies.put(vacancy,new Vacancy(v.id,v.role,target,v.work,v.workBlock));
        var r=inhabitant(t,vacancy);
        if(r!=null)missing(t,r.npc,-1);
        changed();
    }
    public static long required(int vacancies){return (long)SettlementRoles.get().dailyWageSpur*vacancies;}
    public record Entry(Town town,Resident resident){}
    public @Nullable Entry next(){List<Entry> entries=new ArrayList<>();for(Town t:towns.values())for(Resident r:t.residents.values())entries.add(new Entry(t,r));if(entries.isEmpty())return null;if(cursor>=entries.size())cursor=0;return entries.get(cursor++);}
    private void own(Town t){if(t==null||towns.get(t.core)!=t)throw new IllegalArgumentException("unknown settlement");}
    boolean claimed(long pos){return claims.contains(pos);}
    private static void near(long core,long pos){BlockPos c=BlockPos.of(core),p=BlockPos.of(pos);if(Math.abs((long)c.getX()-p.getX())>64||Math.abs((long)c.getZ()-p.getZ())>64||Math.abs((long)c.getY()-p.getY())>32)throw new IllegalArgumentException("outside settlement range");}
    @Override CompoundTag encode(CompoundTag root){
        if (census) root.putInt("Schema",contracts.isEmpty()?2:3);
        ListTag all=new ListTag();
        for(Town t:towns.values()){CompoundTag row=new CompoundTag();row.putUUID("TownId",t.id);row.putLong("Core",t.core);row.putUUID("Owner",t.owner);if(t.treasury!=null)row.putLong("Treasury",t.treasury);row.putLongArray("Homes",t.homes.stream().mapToLong(Long::longValue).toArray());ListTag vacancies=new ListTag();
            for(Vacancy v:t.vacancies.values()){CompoundTag n=new CompoundTag();n.putUUID("Id",v.id);n.putString("Role",v.role);n.putLong("Bed",v.bed);n.putLong("Work",v.work);n.putString("Block",v.workBlock);vacancies.add(n);}row.put("Vacancies",vacancies);ListTag residents=new ListTag();
            for (Resident r:t.residents.values()) {
                CompoundTag n=new CompoundTag();
                n.putUUID("Npc",r.npc);
                n.putUUID("Vacancy",r.vacancy);
                n.putString("Phase",r.phase.name());
                n.putLong("MissingSince",r.missingSince);
                n.putLong("InvitedAt",r.invitedAt);
                if (census) {
                    n.putString("Form",Form.MUNICIPAL.name());
                    n.putUUID("Employer",t.id);
                }
                residents.add(n);
            }
            row.put("Residents",residents);
            if (census) {
                ListTag people=new ListTag();
                for (var p:t.settlers.values()) people.add(SettlementResidency.write(p));
                row.put("Settlers",people);
            }
            if (!contracts.isEmpty()) {
                ListTag accounts=new ListTag();
                for (Account a:t.privateAccounts.values()) accounts.add(a.write());
                row.put("PrivateAccounts",accounts);
            }
            all.add(row);
        }
        root.put("Towns",all);return root;
    }
    public static SettlementRoster load(CompoundTag root,HolderLookup.Provider lookup) {
        return decode(root,"minecraft:overworld");
    }

    static SettlementRoster decode(CompoundTag root,String dimension) {
        var out=new SettlementRoster();
        try {
            boolean signed=root.contains("Schema",Tag.TAG_INT) && root.getInt("Schema")==3;
            out.census=signed || root.contains("Schema",Tag.TAG_INT) && root.getInt("Schema")==2;
            if (out.census) {
                if (!root.contains("Quarantined",Tag.TAG_BYTE) || root.getBoolean("Quarantined"))
                    throw new IllegalArgumentException("invalid census header");
            } else header(root);
            out.generation(root);
            boolean legacy=!root.contains("Schema");
            for(Tag entry:rows(root,"Towns",MAX_TOWNS)) {
                CompoundTag row=(CompoundTag)entry;
                long core=number(row,"Core");
                UUID owner=row.getUUID("Owner");
                if(legacy&&row.contains("TownId"))throw new IllegalArgumentException("missing schema");
                UUID id=legacy ? UUID.nameUUIDFromBytes(("frontier:v0:"+dimension+":"+owner+":"+core)
                        .getBytes(StandardCharsets.UTF_8)) : row.getUUID("TownId");
                Town town=out.register(core,owner,id);
                if(row.contains("Treasury"))out.treasury(town,number(row,"Treasury"));
                if(!row.contains("Homes",Tag.TAG_LONG_ARRAY)||row.getLongArray("Homes").length>RECORD_LIMIT)
                    throw new IllegalArgumentException("invalid housing list");
                for(long bed:row.getLongArray("Homes"))out.registerHome(town,bed);
                for(Tag item:rows(row,"Vacancies",RECORD_LIMIT)) {
                    var n=(CompoundTag)item;
                    out.registerVacancy(town,new Vacancy(n.getUUID("Id"),n.getString("Role"),number(n,"Bed"),
                            number(n,"Work"),n.getString("Block")));
                }
                for(Tag item:rows(row,"Residents",RECORD_LIMIT)) {
                    var n=(CompoundTag)item;
                    if (out.census) {
                        if (!Form.MUNICIPAL.name().equals(n.getString("Form")) || !n.hasUUID("Employer")
                                || !id.equals(n.getUUID("Employer")))
                            throw new IllegalArgumentException("invalid municipal employer");
                    } else if (n.contains("Form") || n.contains("Employer"))
                        throw new IllegalArgumentException("unversioned municipal employer");
                    if (n.contains("PrivateChest") || n.contains("LotOwner") || n.contains("Contract"))
                        throw new IllegalArgumentException("conflicting municipal identity");
                    out.registerResident(town,new Resident(n.getUUID("Npc"),n.getUUID("Vacancy"),
                            Phase.valueOf(n.getString("Phase")),number(n,"MissingSince"),number(n,"InvitedAt")));
                }
                if (out.census) {
                    for (Tag item:rows(row,"Settlers",RECORD_LIMIT))
                        out.registerSettler(town,SettlementResidency.read((CompoundTag)item));
                } else if (row.contains("Settlers")) throw new IllegalArgumentException("unversioned census");
                if (signed) {
                    for (Tag item:rows(row,"PrivateAccounts",PrivatePayroll.LIMIT))
                        out.registerAccount(town,Account.read((CompoundTag)item));
                } else if (row.contains("PrivateAccounts")) throw new IllegalArgumentException("unversioned contracts");
            }
            if (signed && out.contracts.isEmpty()) throw new IllegalArgumentException("missing private accounts");
        } catch(RuntimeException invalid) {
            out=new SettlementRoster();
            out.quarantine(root,invalid);
        }
        out.setDirty(false);
        return out;
    }
}
