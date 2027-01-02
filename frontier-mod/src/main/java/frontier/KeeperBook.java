package frontier;

import frontier.SettlementRoster.Resident;
import frontier.SettlementRoster.Vacancy;
import frontier.SettlementService.Context;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import static frontier.LandBook.Action.*;
import static frontier.Territory.require;

/** The player chooses a registered home or an actual applicant. Neither ID comes from the client. */
final class KeeperBook {
    private static final String CHANGED="Условия изменились. Обновите список вакансий";
    private static final String KEEPER_CHANGED="Условия изменились. Обновите список кладовщиков";
    enum Role {
        KEEPER("warehouse_keeper","Кладовщик"), ANIMAL("husbandry","Животновод"), CHEESE("cheesemaker","Сыровар"), COOK("cook","Повар");
        final String id,label;
        Role(String id,String label) {this.id=id;this.label=label;}
        LandBook.Action list() {return this==KEEPER?KEEPER_LIST:DAIRY_STAFF;}
        LandBook.Action open() {return this==KEEPER?KEEPER_OPEN:DAIRY_OPEN;}
        LandBook.Action hire() {return this==KEEPER?KEEPER_HIRE:DAIRY_HIRE;}

        static Role selected(LandBook.Request q) {
            if (q.action()==KEEPER_LIST || q.action()==KEEPER_OPEN || q.action()==KEEPER_HIRE) {
                require(q.choice()==0,KEEPER_CHANGED);
                return KEEPER;
            }
            require((q.action()==DAIRY_STAFF || q.action()==DAIRY_OPEN || q.action()==DAIRY_HIRE)
                    && q.id().equals(LandBook.NONE) && q.center().equals(q.first()),CHANGED);
            return switch (q.choice()) {
                case 0 -> ANIMAL;
                case 1 -> CHEESE;
                case 2 -> COOK;
                default -> throw new IllegalArgumentException(CHANGED);
            };
        }
    }
    private KeeperBook() {}

    private record Terms(Role role,UUID town,UUID parcel,BlockPos work,Long treasury,int wage,long funds,long required,
                         Vacancy vacancy,Resident resident) {}
    private record Row(BlockPos bed,BlockState head,BlockState foot,String phase,String name,String reason) {
        LandBook.Action action(Role role) {
            if (!reason.isEmpty()) return null;
            return switch (phase) {
                case "FREE" -> role.open();
                case "INVITED" -> role.hire();
                default -> null;
            };
        }
    }
    private record Review(Terms terms,WarehouseCertificate certificate,BlockEntity source,ChestBlockEntity cash,
                          Entity applicant,List<Row> rows) {}

    private record Choice(Row row,WeakReference<BlockEntity> head) {}

    /** Valid for one attempt in one open menu. Never pin chunks or NPCs after the player walks away. */
    record Offer(long expires,Terms terms,WarehouseCertificate certificate,WeakReference<BlockEntity> source,
                 WeakReference<ChestBlockEntity> cash,WeakReference<Entity> applicant,Map<Long,Choice> rows) {
        Row choose(Context c,Review now,LandBook.Request q) {
            var choice=rows.get(q.revision());
            require(c.level().getGameTime()<expires && choice!=null && choice.row.action(terms.role)==q.action()
                    && terms.equals(now.terms) && now.certificate==certificate && source.get()==now.source
                    && cash.get()==now.cash && applicant.get()==now.applicant && now.rows.contains(choice.row)
                    && choice.head.get()==c.level().getBlockEntity(choice.row.bed),terms.role==Role.KEEPER?KEEPER_CHANGED:CHANGED);
            return choice.row;
        }
    }

    private static boolean accessible(Context c,BlockPos... positions) {
        var l=c.level();
        for (var p:positions)
            if (!l.isInWorldBounds(p) || !l.getWorldBorder().isWithinBounds(p) || !l.hasChunkAt(p)
                    || !l.mayInteract(c.actor(),p)) return false;
        return CourierAccess.permitted(l,c.actor(),positions);
    }

    private static String issue(Context c,Terms t) {
        var payroll=SettlementPayroll.get(c.level());
        if (payroll.quarantined() || payroll.held(c.town().core())) return "Сначала сверьте ведомость";
        if (CourierJob.book(c.level()).occupied(t.work)) return "Завершите доставку или возврат груза";
        if (t.treasury==null) return "Сначала назначьте казну";
        if (t.funds<0) return "Проверьте доступ к казне";
        if (t.funds<t.required) return "Пополните казну на "+(t.required-t.funds)+" spur";
        if (t.vacancy==null) {
            if (c.roster().claimed(t.work.asLong())) return "Рабочая точка занята";
            if (c.town().vacancies().size()+c.town().settlers().size()>=SettlementRoster.MAX_VACANCIES)
                return "Нет места для новой вакансии";
        }
        if (!EasyNpcBridge.availability().available() || !SettlementRoles.get().contains(t.role.id))
            return "Наём по этой профессии сейчас недоступен";
        return "";
    }

    static Entity worker(Context c,Resident resident) {
        if (resident==null) return null;
        var level=c.level();
        var found=EasyNpcBridge.find(resident.npc(),level);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(
                SettlementService.identity(level,c.town(),resident.npc()),level,found.handle())) return null;
        var npc=EasyNpcBridge.entity(found.handle());
        return npc!=null && npc.isAlive() && !npc.isRemoved() && npc==level.getEntity(resident.npc())?npc:null;
    }

    static String name(Entity npc,String fallback) {
        if (npc==null) return "";
        String s=npc.getName().getString().replaceAll("[\\p{Cntrl}§]"," ").strip();
        if (s.isBlank() || s.matches("(?i).*[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}.*")) return fallback;
        return s.substring(0,Math.min(60,s.length()));
    }

    private static Row row(Context c,Terms t,BlockPos bed,Entity npc,String issue) {
        var l=c.level();
        var resident=t.resident;
        String name=name(npc,t.role.label);
        BlockState head=null,foot=null;
        if (issue.isEmpty()) try {
            require(bed.equals(SettlementService.bedHead(l,bed)),"");
            head=l.getBlockState(bed);
            var other=bed.relative(head.getValue(BedBlock.FACING).getOpposite());
            require(accessible(c,bed,other),"");
            foot=l.getBlockState(other);
        } catch (IllegalStateException|IllegalArgumentException invalid) {
            issue="Проверьте кровать и доступ к ней";
        }
        String phase;
        if (t.vacancy==null) phase="FREE";
        else if (resident==null) {
            phase="WAITING";
            if (issue.isEmpty()) issue="Ждём соискателя у свободной кровати";
        } else switch (resident.phase()) {
            case INVITED -> {
                phase="INVITED";
                if (l.getGameTime()-resident.invitedAt()>=SettlementRoles.get().applicantWaitTicks)
                    issue="Срок приглашения истёк";
                else if (npc==null || !accessible(c,npc.blockPosition()))
                    issue="Соискатель недоступен";
            }
            case HIRED -> {
                phase="HIRED";
                if (npc==null || resident.missingSince()!=-1) issue="Проверьте работника и его жильё";
            }
            default -> {
                phase="HELD";
                issue=resident.phase()==SettlementRoster.Phase.PENDING
                        ?"Ожидаем подтверждения прибытия":"Ожидаем подтверждения ухода";
            }
        }
        return new Row(bed,head,foot,phase,name,issue);
    }

    private static BlockEntity station(Context c,BlockPos work,Role role) {
        var level=c.level();
        var land=Territory.get(level);
        require(land.inside(c.town().id(),work) && work.closerThan(c.core().getBlockPos(),64)
                && level.hasChunkAt(work) && LandSurvey.get(level).at(work)==null,
                "Проверьте границы поселения и назначение рабочего места");
        if (role!=Role.COOK) return DairyAccess.station(c,work);
        var pot=level.getBlockEntity(work);
        require(pot!=null && !pot.isRemoved() && accessible(c,work)
                && BuiltInRegistries.BLOCK.getKey(pot.getBlockState().getBlock()).toString().equals("tfc:pot")
                && DairyAccess.site(c,work),
                "Выберите установленный котелок TFC на свободном месте в поселении");
        return pot;
    }

    static void inspect(Context c,BlockPos pos,CompoundTag out) {
        if (!c.level().hasChunkAt(pos)) return;
        var block=BuiltInRegistries.BLOCK.getKey(c.level().getBlockState(pos).getBlock()).toString();
        boolean pot=block.equals("tfc:pot");
        if (!pot && !block.equals("minecraft:chest")) return;
        var v=c.town().vacancies().stream().filter(job->job.work()==pos.asLong()).findFirst().orElse(null);
        if (v==null && c.roster().claimed(pos.asLong())) return;
        if (v!=null && (!block.equals(v.workBlock()) || !(pot?v.role().equals(Role.COOK.id)
                :v.role().equals(Role.ANIMAL.id) || v.role().equals(Role.CHEESE.id)))) return;
        try {
            station(c,pos,pot?Role.COOK:Role.ANIMAL);
            out.putLong("StaffWork",pos.asLong());
            out.putString("StaffRole",v==null?(pot?Role.COOK.id:"chest"):v.role());
        } catch (IllegalArgumentException|IllegalStateException unavailable) {
            // Preserve ordinary inspection of a chest or pot that cannot become a workplace.
        }
    }

    private static Review review(Context c,LandBook.Request q,Role role) {
        var town=c.town();
        var work=q.first();
        var level=c.level();
        var land=Territory.get(level);
        var p=land.at(work);
        BlockEntity source;
        if (role==Role.KEEPER) {
            require(p!=null && p.id().equals(q.id()),"Выберите сундук принятого склада");
            source=WarehouseSupply.connected(c.actor(),town.id(),work);
        } else source=station(c,work,role);
        var v=town.vacancies().stream().filter(job->job.work()==work.asLong()).findFirst().orElse(null);
        require(v==null || role.id.equals(v.role()) && (role==Role.KEEPER
                || v.workBlock().equals(BuiltInRegistries.BLOCK.getKey(source.getBlockState().getBlock()).toString())),
                "Здесь уже есть другое рабочее место");
        var resident=v==null?null:c.roster().inhabitant(town,v.id());
        var npc=worker(c,resident);
        long funds=-1;
        ChestBlockEntity cash=null;
        if (town.treasury()!=null) {
            var till=BlockPos.of(town.treasury());
            if (accessible(c,till) && level.getBlockEntity(till) instanceof ChestBlockEntity chest) {
                try { funds=SettlementService.balance(c);cash=chest; }
                catch (IllegalArgumentException unavailable) { /* An unreadable balance is not zero. */ }
            }
        }
        var terms=new Terms(role,town.id(),p==null?LandBook.NONE:p.id(),work,town.treasury(),SettlementRoles.get().dailyWageSpur,funds,
                SettlementRoster.required(town.vacancies().size()+(v==null?1:0)),v,resident);
        String issue=issue(c,terms);
        var rows=new ArrayList<Row>();
        if (v!=null) rows.add(row(c,terms,BlockPos.of(v.bed()),npc,issue));
        else town.homes().stream().filter(town::freeHome).map(BlockPos::of).sorted()
                .forEach(bed->rows.add(row(c,terms,bed,null,issue)));
        return new Review(terms,role==Role.KEEPER?land.certificate(p.id()):null,source,cash,npc,List.copyOf(rows));
    }

    static void page(Context c,LandBook.Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу поселения");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.keeperOffer;
        menu.keeperOffer=null;
        menu.deliveryOffer=null;
        menu.supplyOffer=null;
        LandFoundation.validate(c);
        require(menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core())
                && accessible(c,menu.corePos()),"Проверьте доступ к действующей фактории");
        var role=Role.selected(q);
        require(q.first().equals(q.last()) && (q.action()==role.list()?q.revision()==0:
                (q.action()==role.open() || q.action()==role.hire()) && q.revision()!=0 && offer!=null),role==Role.KEEPER?KEEPER_CHANGED:CHANGED);
        var now=review(c,q,role);
        String message="";
        if (q.action()!=role.list()) {
            var selected=offer.choose(c,now,q);
            if (q.action()==role.open()) {
                SettlementService.vacancy(c,role.id,selected.bed,q.first());
                message="Вакансия открыта. Дождитесь соискателя";
            } else {
                SettlementService.hire(c,now.terms.resident.npc());
                message=role.label+" нанят. Аванс можно выдать отдельно";
            }
            now=review(c,q,role);
        }
        var rows=new ListTag();
        var signatures=new HashMap<Long,Choice>();
        for (var r:now.rows) {
            long signature=0;
            if (r.action(role)!=null) {
                do signature=UUID.randomUUID().getLeastSignificantBits();
                while (signature==0 || signatures.containsKey(signature));
                signatures.put(signature,new Choice(r,new WeakReference<>(c.level().getBlockEntity(r.bed))));
            }
            var tag=new CompoundTag();
            tag.putLong("Bed",r.bed.asLong());
            tag.putString("Phase",r.phase);
            tag.putString("Name",r.name);
            tag.putString("Reason",r.reason);
            tag.putLong("Signature",signature);
            rows.add(tag);
        }
        if (!signatures.isEmpty()) menu.keeperOffer=new Offer(c.level().getGameTime()+1200,now.terms,now.certificate,
                new WeakReference<>(now.source),new WeakReference<>(now.cash),new WeakReference<>(now.applicant),
                Map.copyOf(signatures));
        out.putLong("Pos",now.terms.work.asLong());
        if (role==Role.KEEPER) out.putUUID("Parcel",now.terms.parcel);
        else out.putString("Role",role.id);
        out.putInt("Wage",now.terms.wage);
        out.putLong("Treasury",now.terms.funds);
        out.putLong("Required",now.terms.required);
        out.put("Keepers",rows);
        out.putString("Message",rows.isEmpty()?"Зарегистрируйте свободную кровать":message);
    }
}
