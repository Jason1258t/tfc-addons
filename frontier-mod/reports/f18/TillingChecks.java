package frontier;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Unbreakable;

public final class TillingChecks {
    static int checks;
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    private static void shortage(SimpleContainer chest,int count,int missing) {
        try {
            FieldGround.hoeSlots(chest,count);
            throw new AssertionError("accepted insufficient tools");
        } catch (IllegalArgumentException ex) {
            check(ex.getMessage().endsWith("· "+missing),"shortage");
        }
    }

    private static void tools() {
        var chest=new SimpleContainer(7);
        chest.setItem(0,new ItemStack(Items.DIAMOND_HOE));
        chest.setItem(1,new ItemStack(Items.IRON_HOE));
        chest.setItem(2,new ItemStack(Items.IRON_SHOVEL));
        var infinite=new ItemStack(Items.IRON_HOE);
        infinite.set(DataComponents.UNBREAKABLE,new Unbreakable(true));
        chest.setItem(4,infinite);
        check(FieldGround.hoeSlots(chest,0).length==0,"existing farmland");
        shortage(chest,1,1);
        var first=new ItemStack(Items.STONE_HOE);
        first.setDamageValue(first.getMaxDamage()-1);
        int before=first.getDamageValue();
        chest.setItem(3,first);
        var second=new ItemStack(Items.IRON_HOE);
        second.setDamageValue(second.getMaxDamage()-2);
        chest.setItem(6,second);
        check(Arrays.equals(FieldGround.hoeSlots(chest,3),new int[]{3,6,6}),"one use then replacement");
        shortage(chest,5,2);
        check(chest.getItem(3)==first && first.getDamageValue()==before && second.getDamageValue()==second.getMaxDamage()-2,
                "quote damaged tools");
        first.setDamageValue(first.getMaxDamage());
        shortage(chest,3,1);
        first.setDamageValue(0);
        first.setCount(2);
        shortage(chest,3,1);
    }

    private static CompoundTag site(FieldLayout.Plan plan) {
        var r=new CompoundTag();
        for (var key:List.of("Order","Town","Owner","Farmer")) r.putUUID(key,UUID.randomUUID());
        r.putLong("Core",plan.first().west(4).asLong());
        r.putLong("Work",plan.first().west(2).above().asLong());
        r.putLong("First",plan.beds().getFirst().asLong());
        r.putLongArray("Beds",plan.beds().stream().mapToLong(BlockPos::asLong).toArray());
        r.putInt("Layout",plan.code());
        if (plan.dry()) r.putBoolean("Dry",true);
        else r.putLong("Outlet",plan.valve().asLong());
        r.putInt("Min",0);
        r.putInt("Max",100);
        r.putBoolean("Ready",false);
        return r;
    }

    private static void roundTrip(CompoundTag row,boolean expected) {
        var root=new CompoundTag();
        root.putInt("Schema",1);
        root.putBoolean("Quarantined",false);
        var sites=new ListTag();
        sites.add(row);
        root.put("Sites",sites);
        var loaded=Earthworks.load(root.copy());
        check(loaded.quarantined()!=expected && loaded.save(new CompoundTag(),null).equals(root),"load "+row);
    }

    private static void persist() {
        for (int code=1;FieldLayout.valid(code);code++) {
            var plan=FieldLayout.place(code,new BlockPos(136,137,-508));
            var r=site(plan);
            roundTrip(r,true);
            int size=plan.beds().size();
            var cells=Collections.nCopies(size,new WaterPlan.Cell(15,WaterPlan.Layer.SOIL,false,true,false));
            var design=new WaterPlan.Design(Collections.nCopies(size,WaterPlan.Layer.SOIL),false,0);
            long mask=(1L<<size)-1;
            for (int remaining=size;remaining>0;remaining--) {
                r.putLong("Till",mask);
                roundTrip(r,true);
                var estimate=new FieldGround.Survey(cells,design,0,0,plan.dry()?0:size,null,mask).summary();
                check(estimate.startsWith("Вспахать · "+remaining+" из "+size+" · "),"signed count");
                check(plan.dry()?!estimate.contains("мБ"):estimate.endsWith((25*size)+" мБ"),"post-tilling estimate");
                mask&=mask-1;
            }
            if (code!=1 && code!=32 && code!=36) continue;
            for (var invalid:new long[]{-1,0,1L<<size}) {
                r.putLong("Till",invalid);
                roundTrip(r,false);
            }
            r.putInt("Till",1);
            roundTrip(r,false);
            r.putLong("Till",1);
            r.putBoolean("Ready",true);
            roundTrip(r,false);
            r.putBoolean("Ready",false);
            r.remove("Layout");
            roundTrip(r,false);
        }
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        tools();
        persist();
        System.out.println("PASS tilling "+checks+" checks, hoe slots, durability budget, quotes, 36 layouts and partial saves");
    }
}
