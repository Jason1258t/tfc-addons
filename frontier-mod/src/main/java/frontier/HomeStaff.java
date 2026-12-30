package frontier;

import frontier.HomeRequest.Action;
import frontier.SettlementService.Context;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import static frontier.HomeRequest.Action.*;
import static frontier.Territory.require;

/** The map picks physical anchors. The existing roster, payroll and applicant provide all identities. */
final class HomeStaff {
    private HomeStaff() {}

    // Only these professions use a standalone municipal work chest here.
    static String profession(int index) {
        return switch (index) {
            case 0 -> "builder";
            case 1 -> "artisan";
            default -> throw new IllegalArgumentException("Выберите профессию");
        };
    }

    record Terms(Action action, String role, BlockPos point, BlockPos head, BlockEntity anchor, BlockEntity pillow,
                 Long treasury, BlockEntity cash, long funds, int wage, long required,
                 SettlementRoster.Vacancy job, SettlementRoster.Resident person, long replacementFunds) {
        void apply(Context c) {
            switch (action) {
                case TREASURY, REBIND -> SettlementService.bindTreasury(c,point);
                case BED -> SettlementService.registerHome(c,head);
                case OPEN -> SettlementService.vacancy(c,role,head,point);
                case INVITE -> SettlementService.invite(c,job.id());
                case HIRE -> SettlementService.hire(c,person.npc());
                case ADVANCE -> MunicipalAdvance.issue(c,person.npc(),wage);
                default -> throw new IllegalStateException("Обновите условия найма");
            }
        }
    }

    private static void accessible(Context c,BlockPos pos) {
        var l=c.level();
        var land=Territory.get(l);
        require(l.isInWorldBounds(pos) && l.getWorldBorder().isWithinBounds(pos) && l.hasChunkAt(pos)
                && land.inside(c.town().id(),pos) && l.mayInteract(c.actor(),pos)
                && CourierAccess.permitted(l,c.actor(),new BlockPos[]{pos}),
                "Проверьте границы и право доступа · "+pos.toShortString());
    }

    private static BlockPos bed(Context c,BlockPos point,boolean registering) {
        accessible(c,point);
        var l=c.level();
        require(l.getBlockState(point).getBlock() instanceof BedBlock,"Укажите точкой Б свободную кровать");
        var head=SettlementService.bedHead(l,point);
        var state=l.getBlockState(head);
        var foot=head.relative(state.getValue(BedBlock.FACING).getOpposite());
        accessible(c,head);
        accessible(c,foot);
        if (registering) {
            var land=Territory.get(l);
            require(!c.roster().claimed(head.asLong()) && !c.roster().claimed(foot.asLong()),"Место уже занято");
            if (land.at(head)!=null || land.at(foot)!=null) {
                var id=HomeResidence.booking(l,head);
                require(id!=null && id.equals(HomeResidence.booking(l,foot)),"Выберите свободную площадку или койку сданного дома");
                HomeResidence.validateBed(c,head);
            }
        }
        require(!state.getValue(BedBlock.OCCUPIED) && !l.getBlockState(foot).getValue(BedBlock.OCCUPIED),
                "На кровати спят");
        return head;
    }

    /** Same checks for the hint, the vacancy preview and final confirmation. */
    static BlockPos freeBed(Context c,BlockPos point) {
        var head=bed(c,point,false);
        require(c.town().freeHome(head.asLong()),"Койка занята или ещё не внесена в книгу. Зарегистрируйте её через А");
        HomeResidence.validateBed(c,head);
        arrival(c,head);
        return head;
    }

    private static void arrival(Context c,BlockPos head) {
        BlockPos at;
        try {
            at=SettlementService.access(c.level(),head);
        } catch (IllegalArgumentException blocked) {
            throw new IllegalArgumentException("Освободите место для приезда у койки · "+head.toShortString());
        }
        accessible(c,at);
        var parcel=Territory.get(c.level()).at(at);
        require(parcel==null || parcel.town().equals(c.town().id()) && parcel.owner().equals(c.actor().getUUID()),
                "Место приезда на чужом участке · "+at.toShortString());
    }

    static SettlementRoster.Vacancy unfilled(SettlementRoster roster,SettlementRoster.Town town,BlockPos a) {
        return town.vacancies().stream().filter(v->v.work()==a.asLong() && "minecraft:chest".equals(v.workBlock())
                && ("builder".equals(v.role()) || "artisan".equals(v.role())) && roster.inhabitant(town,v.id())==null)
                .findFirst().orElse(null);
    }

    /** Closing an empty job releases the reservation only. No NPC, money, storage or land changes. */
    static SettlementRoster.Vacancy withdrawal(Context c,HomeRequest q,CompoundTag out) {
        accessible(c,q.a());
        var job=unfilled(c.roster(),c.town(),q.a());
        require(q.index()==0 && job!=null,"Вакансия уже занята или закрыта");
        var head=BlockPos.of(job.bed());
        accessible(c,head);
        require(!CourierJob.book(c.level()).occupied(q.a()),"Сначала завершите доставку или верните груз");
        if ("builder".equals(job.role()))
            HomeBuild.checkVacancyRelease(Territory.get(c.level()),c.town().id(),job.id());
        out.putString("Role",job.role());
        out.putLong("JobBed",job.bed());
        out.putString("Status",SettlementRoles.get().labels().get(job.role())+" · освободится койка "+head.toShortString());
        return job;
    }

    static Terms review(Context c,HomeRequest q,CompoundTag out) {
        var t=c.town();
        var l=c.level();
        var a=q.a();
        accessible(c,a);
        // An unavailable bed or insufficient funds can block an invitation without blocking withdrawal.
        if (unfilled(c.roster(),t,a)!=null) out.putBoolean("Vacant",true);
        int wage=SettlementRoles.get().dailyWageSpur;
        var treasury=t.treasury();
        var till=treasury==null?null:BlockPos.of(treasury);
        if (till!=null) accessible(c,till);
        long funds=SettlementService.balance(c);
        out.putString("Funds",till==null?"Сначала укажите казну в точке А":
                "Казна "+till.toShortString()+" · "+funds+" spur");
        var job=t.vacancies().stream().filter(v->v.work()==a.asLong()).findFirst().orElse(null);
        var r=job==null?null:c.roster().inhabitant(t,job.id());
        long required=SettlementRoster.required(t.vacancies().size()+(job==null?1:0));
        String role=profession(q.index());
        Action action;
        BlockPos head=null;
        if (l.getBlockState(a).getBlock() instanceof BedBlock) {
            head=bed(c,a,false);
            if (t.homes().contains(head.asLong())) {
                out.putString("Status",t.freeHome(head.asLong())?"Койка свободна. Отметьте её точкой Б":"Койка закреплена");
                return null;
            }
            bed(c,a,true);
            action=BED;
            out.putString("Status","Новая койка · "+head.toShortString());
        } else {
            require(l.getBlockState(a).is(Blocks.CHEST),"В точке А выберите одиночный сундук или кровать");
            if (job==null && !a.equals(till)) TerritoryGuard.storage(c.actor(),t.id(),a,false);
            else TerritoryGuard.warehouse(c.actor(),t,a);
            if (treasury==null) {
                require(!c.roster().claimed(a.asLong()),"Сундук уже занят");
                action=TREASURY;
                out.putString("Status","Назначьте отдельный сундук для выплат. Положите в него выручку от торговли");
            } else if (a.equals(till)) {
                // Only an explicit pair of old A and new B can change the payer.
                var target=q.b();
                out.putBoolean("TreasurySelected",true);
                if (!a.equals(target)) accessible(c,target);
                if (a.equals(target) || !l.getBlockState(target).is(Blocks.CHEST)) {
                    out.putString("Status","Для смены казны отметьте новый одиночный сундук точкой Б");
                    return null;
                }
                require(!c.roster().claimed(target.asLong()),"Новый сундук уже занят");
                TerritoryGuard.storage(c.actor(),t.id(),target,false);
                long next=SettlementService.replacementBalance(c,target);
                long reserve=SettlementRoster.required(t.vacancies().size());
                out.putString("Status","В сундуке Б "+next+" spur. Резерв по вакансиям "+reserve+" spur");
                require(next>=reserve,"Пополните сундук Б ещё на "+(reserve-next)+" spur");
                return new Terms(REBIND,"",target,null,l.getBlockEntity(target),null,
                        treasury,l.getBlockEntity(a),funds,wage,reserve,null,null,next);
            } else if (job==null) {
                require(!c.roster().claimed(a.asLong()),"Сундук уже занят");
                out.putBoolean("ChooseRole",true);
                out.putString("Role",role);
                head=freeBed(c,q.b());
                require(funds>=required,"Для всех вакансий нужно "+required+" spur. Не хватает "+(required-funds));
                action=OPEN;
                out.putString("Status",SettlementRoles.get().labels().get(role)+" · "+wage+" spur/день · койка "+head.toShortString());
            } else {
                role=job.role();
                require("builder".equals(role) || "artisan".equals(role),"Здесь работает другой специалист");
                out.putString("Role",role);
                head=bed(c,BlockPos.of(job.bed()),false);
                require(head.asLong()==job.bed(),"Восстановите прежнее направление койки");
                if (r==null) {
                    HomeResidence.validateBed(c,head);
                    arrival(c,head);
                    action=INVITE;
                } else if (r.phase()==SettlementRoster.Phase.INVITED) {
                    HomeResidence.validateBed(c,head);
                    require(l.getGameTime()-r.invitedAt()<SettlementRoles.get().applicantWaitTicks,
                            "Срок приглашения истёк");
                    action=HIRE;
                } else {
                    require(r.phase()==SettlementRoster.Phase.HIRED,"Дождитесь подтверждения прибытия или ухода");
                    var pay=MunicipalAdvance.view(c,r.npc());
                    out.putString("Status",SettlementRoles.get().labels().get(role)+" "+r.npc().toString().substring(0,8)+" · аванс "+pay.advanced()
                            +" · остаток первой ставки "+pay.remaining()+" spur");
                    if (!pay.available()) return null;
                    action=ADVANCE;
                }
                if (action!=ADVANCE) {
                    require(funds>=required,"Пополните казну до "+required+" spur");
                    out.putString("Status",SettlementRoles.get().labels().get(role)+" · "+wage+" spur/день · "+
                            (r==null?"ожидаем кандидата":"кандидат "+r.npc().toString().substring(0,8)));
                }
                if (r!=null) out.putUUID("Worker",r.npc());
            }
        }
        return new Terms(action,role,a,head,l.getBlockEntity(a),head==null?null:l.getBlockEntity(head),
                treasury,till==null?null:l.getBlockEntity(till),funds,wage,required,job,r,0);
    }
}
