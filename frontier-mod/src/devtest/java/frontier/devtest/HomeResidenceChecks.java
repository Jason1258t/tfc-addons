package frontier.devtest;

import frontier.HomeResidence;
import frontier.SettlementRoster;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.SettlementRoster.Phase.*;

/** Persistence and selection only. Live doors, navigation and identity are checked on the stand. */
final class HomeResidenceChecks {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("home residence");
    }

    static void run() {
        var roster=new SettlementRoster();
        var town=roster.ensure(BlockPos.ZERO.asLong(),UUID.randomUUID());
        roster.treasury(town,new BlockPos(10,0,0).asLong());
        var old=new BlockPos(3,0,1);
        var head=new BlockPos(7,1,1);
        var next=new BlockPos(5,0,2);
        for (var bed:java.util.List.of(old,head,next)) roster.addHome(town,bed.asLong());
        var v=roster.addVacancy(town,"artisan",old.asLong(),old.south().asLong(),"minecraft:barrel",128);
        var other=roster.addVacancy(town,"builder",next.asLong(),next.south().asLong(),"minecraft:chest",128);
        var npc=UUID.randomUUID();
        roster.reserve(town,v.id(),npc,128,100L);
        roster.transition(town,npc,PENDING,INVITED);
        check(HomeResidence.candidates(town).isEmpty() && HomeResidence.occupant(town,old)==null);
        check(!town.freeHome(old.asLong()) && !town.freeHome(next.asLong()));
        roster.transition(town,npc,INVITED,HIRED);
        var contract=town.residence(npc).contract();
        check(HomeResidence.candidates(town).equals(java.util.List.of(town.resident(npc))));
        check(npc.equals(HomeResidence.occupant(town,old)) && HomeResidence.occupant(town,head)==null);
        roster.missing(town,npc,120L);
        roster.move(town,v.id(),head.asLong());
        var saved=roster.save(new CompoundTag(),null);
        var copy=SettlementRoster.load(saved,null);
        var restored=copy.town(town.id());
        check(!copy.quarantined() && restored.freeHome(old.asLong()) && !restored.freeHome(head.asLong()));
        check(restored.municipal(npc,v.id()) && restored.resident(npc).missingSince()==-1);
        check(npc.equals(HomeResidence.occupant(restored,head)) && HomeResidence.occupant(restored,old)==null);
        check(restored.residence(npc).contract().equals(contract) && restored.residence(npc).work()==v.work());
        try {
            copy.move(restored,other.id(),head.asLong());
            throw new AssertionError("occupied bed");
        } catch (IllegalArgumentException expected) {
            check(saved.equals(copy.save(new CompoundTag(),null)));
        }
        var vacancy=copy.addVacancy(restored,"artisan",old.asLong(),old.north().asLong(),"minecraft:barrel",192);
        check(copy.inhabitant(restored,vacancy.id())==null && !restored.freeHome(old.asLong()));
        var second=UUID.randomUUID();
        copy.reserve(restored,vacancy.id(),second,192,130L);
        copy.transition(restored,second,PENDING,INVITED);
        check(HomeResidence.candidates(restored).size()==1 && HomeResidence.occupant(restored,old)==null);
        copy.transition(restored,second,INVITED,HIRED);
        var nextHome=new BlockPos(18,1,1);
        copy.addHome(restored,nextHome.asLong());
        copy.move(restored,vacancy.id(),nextHome.asLong());
        var pair=SettlementRoster.load(copy.save(new CompoundTag(),null),null).town(town.id());
        check(HomeResidence.candidates(pair).size()==2 && pair.freeHome(old.asLong())
                && npc.equals(HomeResidence.occupant(pair,head)) && second.equals(HomeResidence.occupant(pair,nextHome))
                && pair.residence(npc).contract().equals(contract) && !pair.residence(second).contract().equals(contract));
        System.out.println("FRONTIER HOME18 roster pass");
    }
}
