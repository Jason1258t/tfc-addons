package frontier;

import frontier.LandBook.Request;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import static frontier.LandBook.Action.*;

public final class DrillBookChecks {
    static final UUID PARCEL=new UUID(18,100);
    static final BlockPos ANCHOR=new BlockPos(1620,199,1605);
    static int checks;
    static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    static void rejected(int code,List<BlockPos> beds) {
        try { FieldDrillBook.strip(code,beds); }
        catch (IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError("accepted wrong beds "+code+" "+beds);
    }

    static void roundTrip(FieldLayout.Plan plan,BlockPos pos,int mode) {
        boolean harvest=mode!=0, surplus=mode==65;
        var card=new CompoundTag();
        card.putBoolean("Success",true);
        card.putString("Action","INSPECT");
        card.putBoolean("Field",true);
        card.putUUID("Parcel",PARCEL);
        card.putLong("Version",55);
        var care=new CompoundTag();
        care.putInt("Layout",plan.code());
        care.putUUID("CareOrder",new UUID(18,5));
        care.putLong("Pos",pos.asLong());
        care.putInt("Beds",6);
        card.put("FieldCare",care);
        var q=LandBook.drillQuote(9,ANCHOR,card,harvest,surplus);
        if (!surplus) check(q.equals(LandBook.drillQuote(9,ANCHOR,card,harvest)),"legacy call");
        check(LandBook.drillQuote(9,ANCHOR,card,false,true)==null,"no consent when sowing");
        check(q!=null && q.action()==DRILL_QUOTE && q.id().equals(PARCEL) && q.revision()==55
                && q.choice()==mode && q.first().equals(pos) && q.last().equals(pos),"quote");
        care.putInt("Layout",32);
        check(LandBook.drillQuote(9,ANCHOR,card,harvest)==null,"not drill");
        care.putInt("Layout",plan.code());
        card.putUUID("Decree",PARCEL);
        check(LandBook.drillQuote(9,ANCHOR,card,harvest)==null,"decree");
        var page=new CompoundTag();
        page.putString("Action","DRILL_QUOTE");
        page.putBoolean("Success",true);
        page.putUUID("Parcel",PARCEL);
        page.putLong("Version",55);
        page.putLong("Pos",pos.asLong());
        page.putLong("Work",ANCHOR.west(10).above().asLong());
        page.putInt("Beds",6);
        page.putLong("First",plan.drillStart().asLong());
        page.putLong("HorsePos",plan.drillStart().above().asLong());
        page.putLong("DrillPos",plan.drillStart().above().relative(plan.heading(),-2).asLong());
        page.putString("Heading",plan.heading().getName());
        page.putString("Crop",plan.dry() && !surplus?"barley":"cabbage");
        if (surplus) page.putBoolean("Surplus",true);
        page.putBoolean("Harvest",harvest);
        page.putString("Estimate","6");
        page.putLong("Signature",8754);
        var signed=LandBook.drillApproval(q,page);
        check(signed!=null && signed.action()==DRILL_ASSIGN && signed.revision()==8754 && signed.id().equals(PARCEL)
                && signed.choice()==q.choice(),"approval");
        for (String key:List.copyOf(page.getAllKeys())) {
            var bad=page.copy();
            bad.remove(key);
            check(LandBook.drillApproval(q,bad)==null,"missing "+key);
        }
        var swapped=page.copy();
        swapped.putBoolean("Surplus",!surplus);
        check(LandBook.drillApproval(q,swapped)==null,"changed consent");
        swapped.putByte("Surplus",(byte)2);
        check(LandBook.drillApproval(q,swapped)==null,"bad consent");
        if (surplus) {
            var grain=page.copy();
            grain.putString("Crop","barley");
            check(LandBook.drillApproval(q,grain)==null,"no barley sale");
        }
        var offer=new FieldDrillBook.Offer(8754,1200,q,null,null,null,null,null,null,null);
        check(offer.matches(signed,1199) && !offer.matches(signed,1200),"expiry");
        for (int other:List.of(-1,0,1,2,32,33,64,65,66,97,129)) if (other!=mode) {
            check(!offer.matches(new Request(9,DRILL_ASSIGN,ANCHOR,pos,pos,PARCEL,8754,other),0),"mode "+other);
            var invalid=new Request(9,DRILL_QUOTE,ANCHOR,pos,pos,PARCEL,55,other);
            check(LandBook.drillApproval(invalid,page)==null,"misdirected quote "+other);
        }
        check(!offer.matches(new Request(9,DRILL_ASSIGN,ANCHOR,pos,pos,PARCEL,8755,q.choice()),0),"nonce");
        check(!offer.matches(new Request(9,DRILL_ASSIGN,ANCHOR,pos,pos,LandBook.NONE,8754,q.choice()),0),"parcel");
        check(!offer.matches(new Request(9,DRILL_ASSIGN,ANCHOR,pos.west(),pos.west(),PARCEL,8754,q.choice()),0),"selection");
        check(!offer.matches(new Request(8,DRILL_ASSIGN,ANCHOR,pos,pos,PARCEL,8754,q.choice()),0),"book");
        check(!offer.matches(new Request(9,PLANT_ASSIGN,ANCHOR,pos,pos,PARCEL,8754,q.choice()),0),"action");
        page.putString("Action","DRILL_ASSIGN");
        page.putUUID("Order",new UUID(18,6));
        check(!LandBook.drillResult(q,page,true),"ambiguous receipt");
        page.remove("Signature");
        check(LandBook.drillResult(q,page,true) && LandBook.drillApproval(q,page)==null,"receipt");
        page.putString("Heading",plan.heading().getOpposite().getName());
        check(!LandBook.drillResult(q,page,true),"reversed");
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),java.util.Map.of());
        Bootstrap.bootStrap();
        check(FieldWork.canSellStrip(FieldCrop.CABBAGE,6) && !FieldWork.canSellStrip(FieldCrop.BARLEY,6)
                && !FieldWork.canSellStrip(FieldCrop.CARROT,6) && !FieldWork.canSellStrip(FieldCrop.CABBAGE,9),"book scope");
        for (var crop:List.of(FieldCrop.CABBAGE,FieldCrop.BARLEY)) {
            var keep=FieldDrillBook.harvestEstimate(crop,null);
            check(keep.contains(crop.label) && keep.contains("останутся") && !keep.contains("spur"),"all kept");
        }
        var sell=FieldDrillBook.harvestEstimate(FieldCrop.CABBAGE,new FarmTax.Rates(17,1000,500));
        check(sell.contains("2 свежих") && sell.contains("6 шт. по 3 spur") && sell.contains("10.0 %")
                && sell.contains("следующего периода 5.0 %"),"scheduled rate");
        System.out.println("DRILL ESTIMATE "+sell.replace('\n','|'));
        for (int code=33;code<=36;code++) {
            var plan=FieldLayout.place(code,ANCHOR);
            var beds=plan.beds().reversed();
            var strip=FieldDrillBook.strip(code,beds);
            var dir=code%2==0?Direction.NORTH:Direction.SOUTH;
            check(strip.first().equals(plan.drillStart()) && strip.heading()==dir && dir!=plan.facing(),"F6 heading");
            var lane=new SowingLane(PARCEL,new UUID(1,1),new UUID(1,2),new UUID(1,3),new UUID(1,4),new UUID(1,5),
                    ANCHOR.west(12).above(2),ANCHOR.west(10).above(),strip.first(),dir,2,FieldCrop.BARLEY);
            check(SownStrip.soils(lane).equals(plan.beds()) && lane.soil(0,-2).above().equals(strip.drill())
                    && lane.total()==6,"mask order");
            rejected(32,beds);
            rejected(37,beds);
            rejected(code,beds.subList(1,6));
            var changed=new ArrayList<>(beds);
            changed.set(1,beds.getFirst());
            rejected(code,changed);
            changed.set(1,beds.getFirst().above());
            rejected(code,changed);
            for (var bed:beds) for (int y=-1;y<=1;y++) for (int mode:List.of(0,1,65))
                roundTrip(plan,bed.above(y),mode);
        }
        System.out.println("PASS DRILL BOOK checks="+checks+" schemes=4 beds=6 layers=3 modes=0,1,65");
    }
}
