package frontier;

import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import static frontier.WaterPlan.Layer.*;
import static frontier.WaterPlan.*;

public final class WaterChecks {
    static void check(boolean yes,String message) {
        if (!yes) throw new AssertionError(message);
    }

    private static int oracle(List<Cell> beds,int low,int high,int[] stock,boolean water,int i) {
        if (i==beds.size()) return 0;
        var c=beds.get(i);
        int best=1000;
        for (var layer:Layer.values()) {
            int k=layer.ordinal();
            boolean swap=c.current()!=layer;
            if (swap && (!c.editable() || stock[k]==0)) continue;
            if (swap) stock[k]--;
            int h=c.rain()+(c.wet() || c.inReach() && water?40:0);
            h=Math.min(100,h*(1<<k)/2);
            if (low<=h && h<=high) best=Math.min(best,(swap?1:0)+oracle(beds,low,high,stock,water,i+1));
            if (swap) stock[k]++;
        }
        return best;
    }

    public static void main(String[] args) {
        var dry=new Cell(31,SOIL,false,true,true);
        var wet=new Cell(31,SOIL,true,true,true);
        var stock=new int[]{1,0,1};
        check(DRAIN.moisture(31,true)==35 && CLAY.moisture(31,true)==100 && SOIL.moisture(31,true)==71,"rounding");
        var mixed=solve(List.of(dry,wet),51,51,stock,true);
        check(mixed==null,"mean 51 hides 31 and 71");
        check(solve(List.of(dry,wet),31,71,stock,false).edits()==0,"both endpoints included");
        var flexible=new Cell(20,CLAY,false,false,true);
        var strict=new Cell(40,CLAY,false,false,true);
        check(solve(List.of(flexible,strict),10,20,new int[]{1,1,0},false).layers().equals(List.of(SOIL,DRAIN)),
                "reserve the only drain for the second cell");
        check(solve(List.of(dry,wet),50,65,stock,true)==null,"no balancing wet with dry");
        check(solve(List.of(dry,new Cell(31,SOIL,false,false,true)),70,72,stock,true)==null,"reach stops");
        check(solve(List.of(new Cell(31,SOIL,false,false,false)),62,62,stock,false)==null,"protected layer");
        check(solve(List.of(dry,dry),46,46,stock,false)==null,"neither bed reaches 46");
        check(solve(List.of(dry,dry),62,62,stock,false)==null,"insufficient clay");
        check(solve(List.of(dry),71,71,stock,true).water(),"extend channel");
        check(solve(List.of(wet),71,71,stock,true).edits()==0,"no stacking");
        check(solve(Collections.nCopies(36,dry),62,62,new int[]{36,36,36},false).edits()==36,"full sowing lane");
        for (int[] range:new int[][]{{-1,1},{60,59},{99,101}}) {
            try { solve(List.of(dry),range[0],range[1],stock,true); throw new AssertionError("bounds"); }
            catch (IllegalArgumentException expected) { }
        }
        var random=new Random(710);
        for (int n=0;n<2000;n++) {
            var cells=new ArrayList<Cell>();
            int[] supply={random.nextInt(5),random.nextInt(5),random.nextInt(5)};
            int count=random.nextInt(8)+1;
            for (int j=0;j<count;j++) cells.add(new Cell(random.nextInt(61),Layer.values()[random.nextInt(3)],
                    random.nextBoolean(),random.nextBoolean(),random.nextBoolean()));
            int low=random.nextInt(101),high=low+random.nextInt(101-low);
            int want=Math.min(oracle(cells,low,high,supply,false,0),2+oracle(cells,low,high,supply,true,0));
            var d=solve(cells,low,high,supply,true);
            check((d==null?1000:d.edits())==want,"oracle "+n);
            if (d!=null) {
                for (int i=0;i<cells.size();i++) {
                    var c=cells.get(i);
                    var layer=d.layers().get(i);
                    if (layer!=c.current()) check(c.editable() && --supply[layer.ordinal()]>=0,"material");
                    int h=c.moisture(layer,d.water());
                    check(h>=low && h<=high,"every bed");
                }
            }
        }
        System.out.println("PASS irrigation 2000 exhaustive comparisons, 36 beds, masked outliers rejected, rounding, stock, range");
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var rows=new ListTag();
        var r=new CompoundTag();
        for (var id:List.of("Order","Town","Farmer","Owner")) r.putUUID(id,UUID.randomUUID());
        r.putLong("Core",new BlockPos(6,201,11).asLong());
        r.putLong("Work",new BlockPos(7,200,4).asLong());
        r.putLong("First",new BlockPos(19,199,4).asLong());
        r.putLong("End",new BlockPos(21,199,15).asLong());
        r.putLong("Outlet",new BlockPos(22,199,10).asLong());
        r.putInt("Min",34); r.putInt("Max",47); r.putBoolean("Ready",false);
        rows.add(r); root.put("Sites",rows);
        var reg=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var data=Earthworks.load(root);
        check(!data.quarantined() && data.save(new CompoundTag(),reg).equals(root),"round trip");
        for (int i=0;i<6;i++) {
            var other=root.copy();
            var list=other.getList("Sites",10);
            var row=list.getCompound(0);
            switch (i) {
                case 0 -> row.putInt("Min",48);
                case 1 -> row.remove("Max");
                case 2 -> row.putLong("End",new BlockPos(21,199,16).asLong());
                case 3 -> row.putLong("Outlet",row.getLong("First"));
                case 4 -> list.add(row.copy());
                case 5 -> row.putLong("End",new BlockPos(21,198,15).asLong());
            }
            var invalid=Earthworks.load(other);
            check(invalid.quarantined() && invalid.save(new CompoundTag(),reg).equals(other),"reject "+i);
        }
        System.out.println("PASS irrigation site, owner, rectangle and outlet persisted, 6 invalid records rejected");
    }
}
