package frontier;

import frontier.SettlementService.Context;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.Territory.require;

/** The market offer tier and the physical settlement stage are independent. */
public final class YardGrowth {
    private YardGrowth() {}
    record Conditions(int groups,boolean paid,boolean reserve,boolean served,boolean food,boolean route) {
        List<String> missing() {
            var issues=new ArrayList<String>();
            if (groups<2) issues.add("Продайте товары двух разных групп на рынке · "+groups+"/2");
            if (!paid) issues.add("Нужен житель с жильём, рабочим местом и выплаченной зарплатой");
            if (!reserve) issues.add("Проверьте кассу и обеспечьте следующую выплату");
            if (!served) issues.add("Выдайте оплаченный заказ на местной кухне");
            if (!food) issues.add("Подготовьте кухню к следующему заказу");
            if (!route) issues.add("Нужен проход от поста к прилавку кухни");
            return List.copyOf(issues);
        }
        boolean ready() { return missing().isEmpty(); }
    }

    private static boolean resident(Context c,SettlementPayroll payroll) {
        for (var r:c.town().residents()) {
            if (r.phase()!=SettlementRoster.Phase.HIRED || r.missingSince()>=0) continue;
            var v=c.town().vacancy(r.vacancy());
            var a=payroll.account(r.npc());
            if (v==null || a==null || a.core()!=c.town().core() || a.status()!=SettlementPayroll.Status.OPEN
                    || a.owed()!=0 || a.paidTotal()<=0 || a.advancePending() || !c.town().homes().contains(v.bed())
                    || !SettlementService.available(c.level(),v)) continue;
            var npc=EasyNpcBridge.find(r.npc(),c.level());
            if (npc.ok() && npc.handle()!=null && EasyNpcBridge.owned(
                    SettlementService.identity(c.level(),c.town(),r.npc()),c.level(),npc.handle())) return true;
        }
        return false;
    }

    private static Conditions conditions(Context c) {
        var payroll=SettlementPayroll.get(c.level());
        boolean trusted=!payroll.quarantined() && !payroll.held(c.town().core());
        boolean reserve=false;
        if (trusted && c.town().treasury()!=null) {
            var pos=BlockPos.of(c.town().treasury());
            try {
                reserve=c.level().hasChunkAt(pos) && c.level().mayInteract(c.actor(),pos)
                        && CourierAccess.permitted(c.level(),c.actor(),new BlockPos[]{pos})
                        && SettlementService.balance(c)>=SettlementRoster.required(c.town().vacancies().size());
            } catch (IllegalArgumentException | IllegalStateException unavailable) { reserve=false; }
        }
        var k=KitchenReadiness.orders(c.actor(),BlockPos.of(c.town().core()));
        return new Conditions(c.core().soldCategories().size(),trusted && resident(c,payroll),
                reserve,k.served(),k.canPrepare(),k.route());
    }

    static int limit(Context c) {
        var book=BlockPos.of(c.town().core());
        var id=YardLand.registered(c.level(),book);
        if (id==null || c.core().postLayout()==null
                || !LandFoundation.layout(c.core()).equals(Territory.get(c.level()).yardLayout(id)))
            return Territory.FIRST_LIMIT;
        return YardInspection.structure(c.level(),c.core()).valid()?Territory.SECOND_LIMIT:Territory.FIRST_LIMIT;
    }

    private record Issue(BlockPos pos,String message,UUID owner) {}

    public static UUID approve(net.minecraft.server.level.ServerPlayer player,BlockPos book,UUID token) {
        return YardLand.approve(player,book,token,()->{
            var c=LandFoundation.context(player,book);
            return c.roster().town(book.asLong())==c.town() && SettlementService.hiringOpen(c.core())
                    && conditions(c).ready() && SettlementService.checkEvidence(c.level(),c.town(),false);
        });
    }

    static String page(Context c,LandBook.Request q,CompoundTag out) {
        var book=BlockPos.of(c.town().core());
        if (q.action()==LandBook.Action.YARD) YardLand.discard(c.actor());
        require(c.roster().town(c.town().core())==c.town() && c.core().postLayout()!=null,
                "Нужны пост I и утверждённые земли");
        if (q.action()==LandBook.Action.UPGRADE) {
            approve(c.actor(),book,q.id());
            return "Двор II зарегистрирован. Проверьте доступную площадь";
        }
        require(q.action()==LandBook.Action.YARD,"Неизвестный шаг приёмки");
        var yard=YardInspection.inspect(c.actor(),book);
        var land=YardLand.preview(c.actor(),book);
        boolean accepted=land.parcel()!=null;
        var issues=new ArrayList<Issue>();
        if (!accepted) for (var why:conditions(c).missing()) issues.add(new Issue(null,why,null));
        for (var row:land.conflicts()) issues.add(new Issue(row.pos(),row.use(),row.owner()));
        for (var row:yard.defects()) issues.add(new Issue(row.pos(),row.message(),null));
        if (!accepted && issues.isEmpty() && (!SettlementService.hiringOpen(c.core())
                || !SettlementService.checkEvidence(c.level(),c.town(),false)))
            issues.add(new Issue(null,"Проверьте пост и учёт выплат из казны",null));
        var columns=new LinkedHashSet<Long>();
        for (var p:YardInspection.extension(yard.layout())) columns.add(p.atY(0).asLong());
        out.putLongArray("Footprint",columns.stream().mapToLong(Long::longValue).toArray());
        out.putLongArray("Overlaps",issues.stream().filter(i->i.pos()!=null)
                .mapToLong(i->i.pos().atY(0).asLong()).distinct().toArray());
        out.putInt("Issues",issues.size());
        out.putBoolean("Yard",true);
        out.putBoolean("Registered",accepted);
        out.putInt("Built",yard.matched());
        if (issues.isEmpty()) {
            require(yard.valid() && land.clear(),"Проверка двора не завершена");
            if (accepted) return "Двор II действует";
            YardLand.offer(c.actor(),book,land,yard,out);
            return "Проверьте восемь сундуков перед приёмкой двора";
        }
        var index=Math.floorMod(q.revision(),issues.size());
        var issue=issues.get(index);
        out.putInt("Issue",index);
        if (issue.owner()!=null) out.putUUID("Holder",issue.owner());
        if (issue.pos()==null) return issue.message();
        out.putLong("Spot",issue.pos().asLong());
        return issue.pos().toShortString()+" · "+issue.message();
    }
}
