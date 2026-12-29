package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;

/** Detached inventory tests. Fixture dates exercise the split and atomic commit.
 * TFC's clock, actual spoilage and the counter's intake need the pack server. */
public final class SurplusChecks {
    private static RegistryAccess lookup;
    private static int checked;
    private static void check(boolean ok,String name) {
        if (!ok) throw new AssertionError(name);
        checked++;
    }
    private static ItemStack harvest(int count,int date) {
        var stack=new ItemStack(Items.CARROT,count);
        stack.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(date));
        return stack;
    }
    private static long date(ItemStack stack) {
        var marker=stack.get(DataComponents.CUSTOM_MODEL_DATA);
        return marker==null?-1:marker.value();
    }
    private static boolean deposit(SimpleContainer chest, List<ItemStack> incoming,boolean market,boolean surplus) {
        return FieldCrop.deposit(chest,lookup,incoming,market,s->s.is(Items.WHEAT_SEEDS),s->s.is(Items.CARROT),
                surplus?SurplusChecks::date:null);
    }
    private static void balance() {
        for (int stock=0;stock<=5;stock++) for (int total=1;total<=15;total++) for (int part=0;part<=total;part++) {
            var chest=new SimpleContainer(27);
            if (stock>0) chest.setItem(2,harvest(stock,30));
            var cargo=new ArrayList<ItemStack>();
            if (part>0) cargo.add(harvest(part,40));
            cargo.add(new ItemStack(Items.WHEAT_SEEDS,2));
            if (total>part) cargo.add(harvest(total-part,40));
            check(deposit(chest,cargo,true,true),"commit");
            int offered=Math.min(6,Math.max(0,total-Math.max(0,2-stock)));
            check(chest.getItem(0).getCount()==offered && (offered==0 || date(chest.getItem(0))==40),"lot");
            check(chest.getItem(1).is(Items.WHEAT_SEEDS) && chest.getItem(1).getCount()==2,"seed reserve");
            check(chest.countItem(Items.CARROT)==stock+total,"conservation");
            check(stock==0 || ItemStack.matches(chest.getItem(2),harvest(stock,30)),"old stock untouched");
            check(cargo.stream().filter(s->s.is(Items.CARROT)).mapToInt(ItemStack::getCount).sum()==total,"incoming changed");
        }
    }
    private static void batches() {
        var chest=new SimpleContainer(27);
        chest.setItem(1,new ItemStack(Items.BEETROOT_SEEDS,4));
        chest.setItem(2,new ItemStack(Items.POTATO,18));
        chest.setItem(3,harvest(12,-4));
        chest.setItem(4,new ItemStack(Items.CARROT,6));
        var lot=List.of(harvest(1,30),harvest(3,31),harvest(5,32),harvest(2,31));
        check(deposit(chest,lot,true,true),"split");
        check(ItemStack.matches(chest.getItem(0),harvest(4,31)),"one date");
        check(chest.getItem(1).getCount()==4 && chest.getItem(1).is(Items.BEETROOT_SEEDS),"foreign seeds");
        check(chest.getItem(2).getCount()==18 && chest.getItem(2).is(Items.POTATO),"other crop");
        check(ItemStack.matches(chest.getItem(3),harvest(12,-4)) && chest.getItem(4).getCount()==6,"rotten and unknown");
        check(chest.countItem(Items.CARROT)==29,"split conservation");
        check(deposit(chest,List.of(harvest(9,31)),true,true) && chest.getItem(0).getCount()==4,"existing lot unchanged");
        chest=new SimpleContainer(27);
        var distinct=harvest(5,40);
        distinct.set(DataComponents.REPAIR_COST,4);
        check(deposit(chest,List.of(harvest(3,40),distinct),true,true)
                && ItemStack.matches(chest.getItem(0),harvest(1,40)) && ItemStack.matches(chest.getItem(3),distinct),
                "different components");
        chest=new SimpleContainer(27);
        check(deposit(chest,List.of(harvest(8,-4),new ItemStack(Items.CARROT,3)),true,true)
                && chest.getItem(0).isEmpty(),"ineligible cargo");
        chest=new SimpleContainer(27);
        chest.setItem(0,new ItemStack(Items.BREAD,3));
        chest.setItem(1,harvest(8,41));
        check(deposit(chest,List.of(harvest(8,42)),true,true) && chest.getItem(0).is(Items.BREAD)
                && chest.getItem(0).getCount()==3 && chest.getItem(1).getCount()==8,"occupied counter");
        chest.removeItemNoUpdate(0);
        chest.removeItemNoUpdate(2);
        check(deposit(chest,List.of(harvest(2,42)),true,true) && chest.getItem(0).isEmpty(),"slot 1 excluded");
    }
    private static void atomicity() {
        var chest=new SimpleContainer(4);
        chest.setItem(2,new ItemStack(Items.DIRT,64));
        chest.setItem(3,new ItemStack(Items.STONE,64));
        var cargo=List.of(new ItemStack(Items.WHEAT_SEEDS),harvest(10,50));
        check(!deposit(chest,cargo,true,true) && chest.getItem(0).isEmpty() && chest.getItem(1).isEmpty()
                && cargo.get(1).getCount()==10 && cargo.getFirst().getCount()==1,"full counter atomic");
        chest.removeItemNoUpdate(2);
        check(deposit(chest,cargo,true,true) && chest.getItem(0).getCount()==6
                && ItemStack.matches(chest.getItem(2),harvest(4,50)),"retry");
        chest=new SimpleContainer(6);
        check(deposit(chest,cargo,false,true) && chest.getItem(0).isEmpty(),"not authorised");
        check(deposit(chest,cargo,true,false) && ItemStack.matches(chest.getItem(0),harvest(1,50)),"legacy one");
        check(!FieldCrop.BARLEY.marketable && FieldCrop.CARROT.marketable && FieldCrop.CABBAGE.marketable,"scope");
    }
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        lookup=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        balance();
        batches();
        atomicity();
        System.out.println("PASS surplus "+checked+" checks, reserve 2, limit 6, dates, stock isolation, atomic refusal and legacy");
    }
}
