package frontier;

import frontier.FieldAccess.Plot;
import frontier.LandReview.Site;
import frontier.LandSurvey.Use;
import frontier.Territory.Kind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** Detached map handover only. No claims about actor permissions or the live world here. */
public final class LandReviewChecks {
    private static final UUID TOWN=new UUID(9,1), OWNER=new UUID(9,2), FARMER=new UUID(9,3);
    private static final BlockPos BED=new BlockPos(4,70,6), WATER=BED.south(2);
    private static int checked;

    private static void check(boolean yes) {
        checked++;
        if (!yes) throw new AssertionError("T3 assertion "+checked);
    }
    private static void denied(Runnable operation) {
        try { operation.run(); }
        catch (IllegalArgumentException | IllegalStateException expected) { checked++; return; }
        throw new AssertionError("unexpected handover");
    }

    private static CompoundTag row(int n,Use use,BlockPos low,BlockPos high,boolean edited) {
        var t=new CompoundTag();
        t.putUUID("Id",new UUID(9,n));
        t.putUUID("Town",TOWN);
        t.putLong("Revision",edited?2:1);
        t.putString("Use",use.name());
        t.putLong("Low",low.asLong());
        t.putLong("High",high.asLong());
        t.putBoolean("Reviewed",edited);
        t.putLongArray("Traces",new long[]{low.asLong()});
        return t;
    }

    private static LandSurvey survey(Use use,BlockPos high) {
        var t=new LandSurvey().save(new CompoundTag(),null);
        var list=new ListTag();
        list.add(row(4,use,BED,high,true));
        list.add(row(5,Use.WATER,WATER,WATER,false));
        list.add(row(6,Use.PRIVATE,BED.west(),BED.west(),false));
        t.put("Findings",list);
        var survey=LandSurvey.load(t);
        check(!survey.quarantined() && survey.list(TOWN).size()==3);
        return survey;
    }

    private static Site site(int order,BlockPos outlet,BlockPos... beds) {
        return new Site(new Plot(new UUID(9,order),TOWN,OWNER,FARMER,BlockPos.ZERO,BED.west(2),beds[0],false),
                List.of(beds),outlet);
    }

    private static void splitCapacity() {
        var original=survey(Use.MILL,BED.east(2)).at(BED);
        var moved=new LandSurvey.Finding(original.id(),TOWN,3,Use.MILL,BED.west(),BED.east(),
                Set.of(BED),true);
        // A newly detected chest remains occupied when the 3-cell boundary moves one cell west.
        var chest=Map.of(BED.east(2),Use.STORAGE);
        denied(()->LandSurvey.stageSplit(3,262144,original,moved,new java.util.LinkedHashMap<>(chest)));
        denied(()->LandSurvey.stageSplit(8192,20,original,moved,new java.util.LinkedHashMap<>(chest)));
        var atLimit=LandSurvey.stageSplit(8191,262143,original,moved,new java.util.LinkedHashMap<>(chest));
        check(atLimit.size()==1 && atLimit.getFirst().traces().equals(chest.keySet()));
        var narrowed=new LandSurvey.Finding(original.id(),TOWN,3,Use.MILL,BED,BED,Set.of(BED),true);
        var adjacent=Map.of(BED.east(),Use.STORAGE,BED.east(2),Use.STORAGE);
        var grouped=LandSurvey.stageSplit(8191,262144,original,narrowed,new java.util.LinkedHashMap<>(adjacent));
        check(grouped.size()==1 && grouped.getFirst().traces().equals(adjacent.keySet()));
        denied(()->LandSurvey.stageSplit(3,262144,original,
                new LandSurvey.Finding(original.id(),TOWN,3,Use.MILL,BED.west(),BED,Set.of(BED),true),
                new java.util.LinkedHashMap<>(adjacent)));
    }

    public static void main(String[] args) throws Exception {
        splitCapacity();
        var field=site(10,null,BED);
        var care=site(11,WATER,BED,BED.east());
        var cross=site(12,null,BED.east(),BED.east(2));
        var both=List.of(field,care);
        denied(()->LandReview.complete(field,both));
        LandReview.complete(care,both);
        denied(()->LandReview.complete(care,List.of(care,cross)));
        denied(()->LandReview.complete(cross,List.of(care,cross)));
        denied(()->LandReview.complete(site(13,null,BED,BED.east()),both));

        // Construct an already verified proposal without introducing a gameplay bypass.
        var ctor=LandReview.class.getDeclaredConstructor(UUID.class,UUID.class,UUID.class,BlockPos.class,Map.class);
        ctor.setAccessible(true);
        var beds=Territory.columns(List.of(BED));
        var water=Territory.columns(List.of(WATER));
        var review=ctor.newInstance(TOWN,OWNER,FARMER,null,Map.of(Kind.FIELD,beds,Kind.WATER,water));
        var land=new Territory(null);
        land.found(TOWN,BlockPos.ZERO,new BlockPos(10,0,10));
        for (var blocked:List.of(survey(Use.PRIVATE,BED),survey(Use.FIELD,BED.east()))) {
            var before=blocked.save(new CompoundTag(),null);
            denied(()->blocked.handover(review,land));
            check(before.equals(blocked.save(new CompoundTag(),null)) && land.at(BED)==null && land.at(WATER)==null);
        }
        var survey=survey(Use.FIELD,BED);
        var neighbour=survey.at(BED.west());
        check(!LandSurvey.covered(survey.at(BED),OWNER,Use.FIELD,beds));
        var road=land.reserve(TOWN,OWNER,Kind.ROAD,Set.of(WATER.above()));
        var before=survey.save(new CompoundTag(),null);
        denied(()->survey.handover(review,land));
        check(before.equals(survey.save(new CompoundTag(),null)) && land.at(BED)==null);
        land.cancelUnstarted(road,OWNER);
        var parcel=survey.handover(review,land);
        check(land.at(BED).id().equals(parcel) && land.at(BED).operator().equals(FARMER));
        check(land.at(WATER).kind()==Kind.WATER && land.at(WATER).operator().equals(OWNER));
        check(survey.at(BED)==null && survey.at(WATER)==null);
        denied(()->survey.handover(review,land));
        var loaded=LandSurvey.load(survey.save(new CompoundTag(),null));
        var territory=Territory.load(null,land.save(new CompoundTag(),null));
        check(loaded.list(TOWN).equals(List.of(neighbour)));
        check(territory.at(BED).equals(land.at(BED)) && territory.at(WATER).equals(land.at(WATER)));
        System.out.println("FRONTIER T3 OFFLINE PASS assertions="+checked);
    }
}
