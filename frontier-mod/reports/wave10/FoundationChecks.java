package frontier;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

public final class FoundationChecks {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        var stick=new CompoundTag();
        var components=new CompoundTag();
        var heat=new CompoundTag();
        stick.putString("id","minecraft:stick");
        stick.put("components",components);
        components.put("tfc:heat",heat);
        check(SurveyFunds.coldStick(stick));
        heat.putFloat("temperature",300f);
        check(!SurveyFunds.coldStick(stick));
        heat.remove("temperature");
        components.putString("minecraft:custom_name","name");
        check(!SurveyFunds.coldStick(stick));
        System.out.println("PASS ordinary TFC stick accepted, hot and renamed sticks rejected");
        for (int mask=0;mask<64;mask++) {
            var facts=new YardGrowth.Conditions((mask&1)+1,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0,
                    (mask&16)!=0,(mask&32)!=0);
            check(facts.ready()==(mask==63));
            check(facts.missing().size()==6-Integer.bitCount(mask));
        }
        System.out.println("PASS 64 yard growth combinations, all six conditions required");
        var roster=new SettlementRoster();
        var owner=UUID.randomUUID();
        var book=new BlockPos(-15,77,32);
        var before=roster.save(new CompoundTag(),null);
        for (int i=0;i<100;i++) roster.proposal(book.east(i).asLong(),owner);
        check(!roster.isDirty() && before.equals(roster.save(new CompoundTag(),null)));
        var t=roster.proposal(book.asLong(),owner);
        var other=roster.proposal(book.asLong(),UUID.randomUUID());
        check(roster.establish(t).id().equals(t.id()));
        check(roster.ensure(book.asLong(),owner).id().equals(t.id()));
        try {
            roster.establish(other);
            throw new AssertionError("stale claim");
        } catch (IllegalArgumentException denied) { check(roster.towns().size()==1); }
        for (var front:Direction.Plane.HORIZONTAL) {
            var post=TradePost.Layout.fromBook(book,front);
            check(post.at(2,1,1).equals(book));
            var a=post.anchor();
            var b=post.at(6,5,6);
            var low=new BlockPos(Math.min(a.getX(),b.getX()),0,Math.min(a.getZ(),b.getZ()));
            var high=low.offset(6,0,6);
            check(LandFoundation.includes(post,low,high));
            check(!LandFoundation.includes(post,low.east(),high));
            check(!LandFoundation.includes(post,low,high.north()));
        }
        var map=new Territory(null);
        map.found(t.id(),book.offset(-9,0,-9),book.offset(9,0,9));
        check(map.marketAllowed(t.id(),book.east()));
        check(!map.marketAllowed(other.id(),book.east()));
        check(!map.marketAllowed(null,book.east()));
        check(!map.marketAllowed(t.id(),book.east(10)));
        map.field(t.id(),owner,owner,java.util.List.of(book.east()),null,true);
        check(!map.marketAllowed(t.id(),book.east()));
        System.out.println("PASS 100 previews without claims, stale owner denied, 4 rotations, market outside/foreign/over field denied");
    }
}
