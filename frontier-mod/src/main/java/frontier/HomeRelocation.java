package frontier;

import frontier.SettlementResidency.Form;
import frontier.SettlementResidency.Person;
import frontier.SettlementService.Context;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.BedBlock;
import org.jetbrains.annotations.Nullable;

import static frontier.Territory.require;

/** The resident answers a specific proposal. Only the server keeps an affirmative answer. */
final class HomeRelocation {
    private HomeRelocation() {}

    record Agreement(Person resident,BlockPos head,BlockPos stand,@Nullable UUID house,
                     @Nullable SettlementRoster.Vacancy vacancy,int before,int after) {}

    static boolean accepts(boolean awake,boolean safe,boolean busy,int before,int after) {
        return awake && safe && !busy && before>=0 && after>=0 && after<=before;
    }

    /** Other municipal cottages already have a move-in page. Private households require a cottage. */
    static List<BlockPos> targets(Context c,Person person,List<BlockPos> free) {
        var land=Territory.get(c.level());
        return free.stream().filter(head->{
            if (person.form()!=Form.MUNICIPAL) return HomeResidence.booking(c.level(),head)!=null;
            var foot=head.relative(c.level().getBlockState(head).getValue(BedBlock.FACING).getOpposite());
            return land.at(head)==null && land.at(foot)==null;
        }).toList();
    }

    static Agreement review(Context c,HomePlan source,Person person,BlockPos head) {
        var town=c.town();
        var level=c.level();
        var npc=person.npc();
        require(person.bed()==source.head().asLong() && person.equals(town.residence(npc)),
                "Жилец сменился. Обновите страницу");
        require(HomeStaff.freeBed(c,head).equals(head) && targets(c,person,List.of(head)).size()==1,
                "Выберите свободную подходящую койку");
        var stand=ResidentRoutines.adjacent(level,head);
        require(stand!=null && stand.equals(SettlementService.access(level,head)),
                "Освободите место у новой койки");
        var work=BlockPos.of(person.work());
        var jobSite=ResidentRoutines.adjacent(level,work);
        require(jobSite!=null,"Освободите место у работы");
        var land=Territory.get(level);
        if (person.form()==Form.MUNICIPAL) {
            var vacancy=town.vacancy(town.resident(npc).vacancy());
            var mob=HomeResidence.employee(c,npc,vacancy);
            require(land.at(stand)==null && land.at(mob.blockPosition())!=land.at(source.head()),
                    "Освободите подход к койке и дождитесь выхода работника из дома");
            int after=HomeResidence.commute(level,mob,stand,null,jobSite);
            return new Agreement(person,head,stand,null,vacancy,-1,after);
        }

        var destination=HomeResidence.booking(level,head);
        require(destination!=null,"Житель согласен рассмотреть только отдельный дом");
        var plan=land.home(destination);
        var found=EasyNpcBridge.find(npc,level);
        if (!found.ok() || found.handle()==null || !EasyNpcBridge.owned(SettlementService.identity(level,town,npc),
                level,found.handle()) || !(EasyNpcBridge.entity(found.handle()) instanceof Mob mob) || !mob.isAlive())
            throw new IllegalArgumentException("Дождитесь жильца в поселении");
        if (person.form()==Form.PRIVATE) {
            var a=town.privateAccounts.get(npc);
            require(a!=null && person.equals(a.person()) && a.available() && !a.lunches().pending()
                    && a.employer().equals(c.actor().getUUID()) && PrivateEmployment.live(level,town,a)==mob,
                    "Проверьте договор и расчёт, дождитесь окончания обеда");
        } else {
            var chest=SettlementService.farmChest(level,work,null);
            require(SettlementImmigration.owns(chest.getPersistentData(),npc),"Проверьте метку хозяйства на сундуке");
        }
        int after=HomeResidence.commute(level,mob,stand,plan.door(),jobSite);
        int before=HomeResidence.commute(level,mob,source.room(),source.door(),jobSite);
        boolean safe=mob.getTarget()==null && !mob.isOnFire() && !mob.isDeadOrDying();
        if (!accepts(!mob.isSleeping(),safe,CourierJob.pending(level,npc),before,after))
            throw new IllegalArgumentException(after>before?"Отказ. Дорога на работу и обратно длиннее · "+before+" → "+after:
                    "Житель сейчас занят. Предложите переезд позже");
        return new Agreement(person,head,stand,destination,null,before,after);
    }

    static void apply(Context c,HomePlan source,Agreement signed) {
        var person=signed.resident();
        require(signed.equals(review(c,source,person,signed.head())),"Условия переезда изменились. Спросите снова");
        var npc=person.npc();
        if (signed.vacancy()!=null) {
            var mob=HomeResidence.employee(c,npc,signed.vacancy());
            SettlementService.moveToRoom(c,signed.vacancy().id(),signed.head());
            HomeResidence.resetRest(c,npc,mob);
        } else {
            var id=SettlementService.identity(c.level(),c.town(),npc);
            c.roster().relocateSettler(c.town(),person,signed.head().asLong(),
                    ()->EasyNpcBridge.changeHome(id,c.level(),signed.stand()));
        }
    }
}
