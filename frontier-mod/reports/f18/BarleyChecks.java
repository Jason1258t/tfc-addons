package frontier;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.dries007.tfc.util.climate.ClimateRange;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import static frontier.FieldCrop.*;

public final class BarleyChecks {
    private static int checks;
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    private static void selection() {
        for (int c=-1;c<=2;c++) for (int r=-1;r<=2;r++) for (int b=-1;b<=2;b++) {
            var veg=FieldCrop.choose(c>=0,c,r>=0,r);
            var expected=c<0?(r<0?null:CARROT):r<0||c<=r?CABBAGE:CARROT;
            check(veg==expected,"old priorities");
            if (b>=0 && (c<0||b<c) && (r<0||b<r)) expected=BARLEY;
            check(FieldCrop.choose(c,r,b)==expected,"deficit "+c+"/"+r+"/"+b);
        }
        check(!BARLEY.marketable && CARROT.marketable && CABBAGE.marketable,"counter eligibility");
        check(new FieldGround.Planting(java.util.Map.of(CARROT,1,CABBAGE,1,BARLEY,1),true).label().equals("морковь × 1 · капуста × 1 · ячмень × 1"),"label");
        check(new FieldGround.Planting(java.util.Map.of(FieldCrop.PUMPKIN,3,FieldCrop.TOMATO,2,CARROT,0),true)
                .label().equals("томат × 2 · тыква × 3"),"repeated harvest labels");
        check(IrrigationForecast.target(CARROT,BARLEY,true)==BARLEY,"actual grain");
        check(IrrigationForecast.target(BARLEY,CARROT,true)==CARROT,"actual vegetable");
        check(IrrigationForecast.target(CARROT,BARLEY,false)==null,"manual mismatch");
        check(IrrigationForecast.target(BARLEY,null,false)==BARLEY,"pre-sowing");
    }

    private static void climate() throws Exception {
        try (var in=BarleyChecks.class.getResourceAsStream("/data/tfc/tfc/climate_range/crop/barley.json")) {
            var range=ClimateRange.CODEC.parse(JsonOps.INSTANCE,JsonParser.parseReader(new InputStreamReader(in))).getOrThrow();
            check(range.checkBoth(10,-7,false) && range.checkBoth(70,23,false),"barley endpoints");
            check(!range.checkBoth(9,18,false) && !range.checkBoth(71,18,false),"water bounds");
            check(!range.checkBoth(35,23.257011f,false) && !range.checkBoth(35,-7.01f,false),"temperature bounds");
            check(range.checkBoth(15,18,false) && range.checkBoth(35,18,false),"dry and wet controls");
        }
    }

    private static void save() {
        for (int c=-1;c<=2;c++) for (int r=-1;r<=2;r++) for (int b=-1;b<=2;b++) {
            int[] stock={c,r,b};
            check(FieldCrop.choose(false,stock)==FieldCrop.choose(stock),"free selection");
            check(FieldCrop.choose(true,stock)==(b>=0?BARLEY:FieldCrop.choose(stock)),"grain first or fallback");
        }
        check(!FieldLayout.grain(0),"manual beds stay independent");
        for (int i=1;FieldLayout.valid(i);i++) check(FieldLayout.grain(i)==(i>=17 && i<=24),"grain layout "+i);
        var lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var soil=new BlockPos(1619,199,1604);
        var valve=soil.south(4);
        var farmer=new UUID(3,1);
        for (var crop:FieldCrop.values()) {
            var order=new IrrigationOrder(new UUID(1,1),new UUID(2,1),new UUID(4,1),new UUID(5,1),crop,
                    Direction.SOUTH,new UUID(6,1),new UUID(7,1),valve,0,true);
            var n=order.save();
            check(n.getString("Crop").equals(crop.id) && order.equals(IrrigationOrder.read(n,valve)),"valve "+crop);
            n.putString("Crop","unknown");
            check(IrrigationOrder.read(n,valve)==null,"unknown valve culture");
        }
        var plot=new FieldAccess.Plot(new UUID(4,1),new UUID(2,1),new UUID(1,1),farmer,
                soil.west(10),soil.west(5),soil,false);
        for (var crops:List.of(List.of(CABBAGE),List.of(CARROT),List.of(BARLEY),List.of(CABBAGE,CARROT,BARLEY))) {
            var fields=new FieldLedger(lookup);
            var beds=java.util.stream.IntStream.range(0,crops.size()).mapToObj(soil::east).toList();
            var plan=fields.accept(plot,beds,1).plan;
            for (int i=0;i<crops.size();i++) {
                var j=plan.beds.get(i);
                j.crop=crops.get(i);
                j.phase=FieldLedger.Phase.GROW;
            }
            var saved=fields.save(new CompoundTag(),lookup);
            var loaded=FieldLedger.load(saved.copy(),lookup);
            check(!loaded.quarantined() && loaded.jobs.get(farmer).plan.beds.stream().map(j->j.crop).toList().equals(crops),
                    "mixed ledger "+crops);
            check(saved.equals(loaded.save(new CompoundTag(),lookup)),"lossless ledger "+crops);
            check(!loaded.jobs.get(farmer).plan.preferGrain,"legacy free selection");
            check(!loaded.jobs.get(farmer).plan.surplus,"legacy sale off");
            var invalid=saved.copy();
            invalid.getList("Jobs",10).getCompound(0).putBoolean("Surplus",true);
            check(FieldLedger.load(invalid,lookup).quarantined(),"sale without market");
            var market=new FieldLedger(lookup);
            var sell=market.accept(new FieldAccess.Plot(plot.order(),plot.town(),plot.owner(),farmer,plot.core(),
                    plot.work(),soil,true),beds,1).plan;
            sell.surplus=true;
            var restored=FieldLedger.load(market.save(new CompoundTag(),lookup),lookup);
            check(!restored.quarantined() && restored.jobs.get(farmer).plan.surplus
                    && restored.jobs.get(farmer).plan.receipt().equals(sell.receipt())
                    && sell.receipt().startsWith("S/"),"sale receipt");
            var previous=plan.receipt();
            plan.preferGrain=true;
            var preferred=fields.save(new CompoundTag(),lookup);
            var active=FieldLedger.load(preferred.copy(),lookup);
            check(!active.quarantined() && active.jobs.get(farmer).plan.preferGrain
                    && active.jobs.get(farmer).plan.receipt().equals("G/"+previous),"policy receipt survives");
            preferred.getList("Jobs",10).getCompound(0).putInt("PreferGrain",1);
            check(FieldLedger.load(preferred,lookup).quarantined(),"invalid policy");
        }
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        selection();
        climate();
        save();
        System.out.println("PASS barley "+checks+" checks, native climate, stable choice, mixed field and valve NBT");
    }
}
