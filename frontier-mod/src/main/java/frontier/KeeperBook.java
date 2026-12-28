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
    private static final String ROLE="warehouse_keeper";
    private static final String CHANGED="Условия изменились. Обновите список кладовщиков";
    private KeeperBook() {}

    private record Terms(UUID town,UUID parcel,BlockPos work,Long treasury,int wage,long funds,long required,
                         Vacancy vacancy,Resident resident) {}
    private record Row(BlockPos bed,BlockState head,BlockState foot,String phase,String name,String reason) {
        LandBook.Action action() {
            if (!reason.isEmpty()) return null;
            return switch (phase) {
                case "FREE" -> KEEPER_OPEN;
                case "INVITED" -> KEEPER_HIRE;
                default -> null;
            };
        }
    }
    private record Review(Terms terms,WarehouseCertificate certificate,ChestBlockEntity source,ChestBlockEntity cash,
                          Entity applicant,List<Row> rows) {}

    private record Choice(Row row,WeakReference<BlockEntity> head) {}

    /** Valid for one attempt in one open menu. Never pin chunks or NPCs after the player walks away. */
    record Offer(long expires,Terms terms,WarehouseCertificate certificate,WeakReference<ChestBlockEntity> source,
                 WeakReference<ChestBlockEntity> cash,WeakReference<Entity> applicant,Map<Long,Choice> rows) {
        Row choose(Context c,Review now,LandBook.Request q) {
            var choice=rows.get(q.revision());
            require(c.level().getGameTime()<expires && choice!=null && choice.row.action()==q.action()
                    && terms.equals(now.terms) && now.certificate==certificate && source.get()==now.source
                    && cash.get()==now.cash && applicant.get()==now.applicant && now.rows.contains(choice.row)
                    && choice.head.get()==c.level().getBlockEntity(choice.row.bed),CHANGED);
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
        if (!EasyNpcBridge.availability().available() || !SettlementRoles.get().contains(ROLE))
            return "Наём кладовщика сейчас недоступен";
        return "";
    }

    private static Entity worker(Context c,Resident resident) {
        if (resident==null) return null;
        var level=c.level();
        var found=EasyNpcBridge.find(resident.npc(),level);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(
                SettlementService.identity(level,c.town(),resident.npc()),level,found.handle())) return null;
        var npc=EasyNpcBridge.entity(found.handle());
        return npc!=null && npc.isAlive() && !npc.isRemoved() && npc==level.getEntity(resident.npc())?npc:null;
    }

    private static String name(Entity npc) {
        if (npc==null) return "";
        String s=npc.getName().getString().replaceAll("[\\p{Cntrl}§]"," ").strip();
        if (s.isBlank() || s.matches("(?i).*[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}.*")) return "Кладовщик";
        return s.substring(0,Math.min(60,s.length()));
    }

    private static Row row(Context c,Terms t,BlockPos bed,Entity npc,String issue) {
        var l=c.level();
        var resident=t.resident;
        String name=name(npc);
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

    private static Review review(Context c,LandBook.Request q) {
        var town=c.town();
        var work=q.first();
        var level=c.level();
        var land=Territory.get(level);
        var p=land.at(work);
        require(p!=null && p.id().equals(q.id()),"Выберите сундук принятого склада");
        var source=WarehouseSupply.connected(c.actor(),town.id(),work);
        var v=town.vacancies().stream().filter(job->job.work()==work.asLong()).findFirst().orElse(null);
        require(v==null || ROLE.equals(v.role()),"Здесь уже есть другое рабочее место");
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
        var terms=new Terms(town.id(),p.id(),work,town.treasury(),SettlementRoles.get().dailyWageSpur,funds,
                SettlementRoster.required(town.vacancies().size()+(v==null?1:0)),v,resident);
        String issue=issue(c,terms);
        var rows=new ArrayList<Row>();
        if (v!=null) rows.add(row(c,terms,BlockPos.of(v.bed()),npc,issue));
        else town.homes().stream().filter(town::freeHome).map(BlockPos::of).sorted()
                .forEach(bed->rows.add(row(c,terms,bed,null,issue)));
        return new Review(terms,land.certificate(p.id()),source,cash,npc,List.copyOf(rows));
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
        require(q.first().equals(q.last()) && q.choice()==0 && (q.action()==KEEPER_LIST?q.revision()==0:
                (q.action()==KEEPER_OPEN || q.action()==KEEPER_HIRE) && q.revision()!=0 && offer!=null),CHANGED);
        var now=review(c,q);
        String message="";
        if (q.action()!=KEEPER_LIST) {
            var selected=offer.choose(c,now,q);
            if (q.action()==KEEPER_OPEN) {
                SettlementService.vacancy(c,ROLE,selected.bed,q.first());
                message="Вакансия открыта. Дождитесь соискателя";
            } else {
                SettlementService.hire(c,now.terms.resident.npc());
                message="Кладовщик нанят. Аванс можно выдать отдельно";
            }
            now=review(c,q);
        }
        var rows=new ListTag();
        var signatures=new HashMap<Long,Choice>();
        for (var r:now.rows) {
            long signature=0;
            if (r.action()!=null) {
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
        out.putUUID("Parcel",now.terms.parcel);
        out.putInt("Wage",now.terms.wage);
        out.putLong("Treasury",now.terms.funds);
        out.putLong("Required",now.terms.required);
        out.put("Keepers",rows);
        out.putString("Message",rows.isEmpty()?"Зарегистрируйте свободную кровать":message);
    }
}
