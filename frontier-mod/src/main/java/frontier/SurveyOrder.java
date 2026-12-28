package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import static frontier.Territory.require;

/** The area reservation, remaining escrow and worker's four receipts share one territorial save. */
final class SurveyOrder {
    static final int CORNERS=4;
    enum Phase { WALKING, BLOCKED, PAUSED, READY, APPROVED, CANCELLED }
    final UUID id,town,owner,worker,vacancy;
    final BlockPos till,work,low,high;
    final int area;
    int visited;
    boolean kit;
    Phase phase=Phase.WALKING;
    String status="Получить рейку и бумагу";
    // Navigation belongs to this process only. Positions and settled points survive reload.
    BlockPos target;
    PostRoute local;
    java.lang.ref.WeakReference<net.minecraft.world.entity.Mob> walker;
    int approach;
    long retry;

    SurveyOrder(UUID id,UUID town,UUID owner,UUID worker,UUID vacancy,BlockPos till,BlockPos work,
                BlockPos low,BlockPos high,int area) {
        this.id=id; this.town=town; this.owner=owner; this.worker=worker; this.vacancy=vacancy;
        this.till=till.immutable(); this.work=work.immutable();
        this.low=low.immutable(); this.high=high.immutable(); this.area=area;
        long width=1L+high.getX()-low.getX(), length=1L+high.getZ()-low.getZ(), height=1L+high.getY()-low.getY();
        require(width>=2 && length>=2 && height>=2 && width<=Territory.MAX_AREA && length<=Territory.MAX_AREA
                && height<=65536 && width*length*height<=65536 && area>0 && area<=width*length
                && !till.equals(work) && low.getY()+1==work.getY() && high.getY()>=work.getY(),
                "Нужны четыре разных угла на высоте рабочего места и до 65536 клеток объёма");
    }
    boolean live() { return phase!=Phase.APPROVED && phase!=Phase.CANCELLED; }
    boolean needsWorker() { return kit || live() && phase!=Phase.READY; }
    int held() { return live()?CORNERS-visited:0; }

    void mark() {
        require(phase==Phase.WALKING && kit && visited<CORNERS,"Углы уже обследованы");
        visited++;
        status=visited==CORNERS?"Вернуть рейку":"Отмечено углов "+visited;
    }

    CompoundTag save() {
        var t=new CompoundTag();
        t.putUUID("Id",id); t.putUUID("Town",town); t.putUUID("Owner",owner);
        t.putUUID("Worker",worker); t.putUUID("Vacancy",vacancy);
        t.putLong("Till",till.asLong()); t.putLong("Work",work.asLong());
        t.putLong("Low",low.asLong()); t.putLong("High",high.asLong());
        t.putInt("Area",area); t.putInt("Visited",visited); t.putInt("Held",held());
        t.putBoolean("Kit",kit); t.putString("Phase",phase.name()); t.putString("Status",status);
        return t;
    }

    static SurveyOrder load(CompoundTag t) {
        var j=new SurveyOrder(t.getUUID("Id"),t.getUUID("Town"),t.getUUID("Owner"),t.getUUID("Worker"),
                t.getUUID("Vacancy"),pos(t,"Till"),pos(t,"Work"),pos(t,"Low"),pos(t,"High"),t.getInt("Area"));
        j.visited=t.getInt("Visited"); j.kit=t.getBoolean("Kit"); j.phase=Phase.valueOf(t.getString("Phase"));
        j.status=t.getString("Status");
        require(t.contains("Area",Tag.TAG_INT) && t.contains("Visited",Tag.TAG_INT) && t.contains("Kit",Tag.TAG_BYTE)
                && t.contains("Held",Tag.TAG_INT) && t.getInt("Held")==j.held() && !j.status.isBlank()
                && j.visited>=0 && j.visited<=CORNERS && (j.visited==0 || j.kit
                    || j.phase==Phase.CANCELLED || j.phase==Phase.READY || j.phase==Phase.APPROVED)
                && (j.phase!=Phase.APPROVED && j.phase!=Phase.READY || j.visited==CORNERS && !j.kit),
                "Повреждён расчёт освоения");
        return j;
    }
    private static BlockPos pos(CompoundTag t,String key) { return BlockPos.of(SettlementData.number(t,key)); }
}
