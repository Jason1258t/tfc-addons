package frontier.devtest;

import frontier.StorageSurvey;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Synchronous, read-only audit of a running server. No test scene, item construction or world lookup. */
@EventBusSubscriber(modid="frontier_devtest")
public final class StorageAuditF15 {
    private static final String PREFIX="FRONTIER F15 ";
    private static final ResourceLocation UPGRADE=ResourceLocation.parse("tfcsbu:fridge_upgrade");
    private static final ResourceLocation RECIPE=ResourceLocation.parse("kubejs:crafting/fridge_upgrade");

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-f15-test").requires(s->s.hasPermission(4))
                .then(Commands.literal("audit").executes(c->{
                    var source=c.getSource();
                    try {
                        var result=audit(source.getLevel());
                        System.out.println(result);
                        source.sendSuccess(()->Component.literal(result),false);
                        return 1;
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                        failure.printStackTrace();
                        source.sendFailure(Component.literal(PREFIX+"ERROR "+failure));
                        return 0;
                    }
                })));
    }

    private static final class Counts {
        int total, matched;
        @Override public String toString() { return matched+"/"+total; }
    }

    private record Recipe(String id,String result,int count,String grid) {}

    private static Recipe recipe(ServerLevel level,ResourceLocation id) throws ReflectiveOperationException {
        var entry=level.getRecipeManager().byKey(id).orElse(null);
        if (entry==null) {
            System.out.println(PREFIX+"RECIPE id="+id+" loaded=false");
            return new Recipe("none","none",0,"none");
        }
        var recipe=entry.value();
        // Vanilla and KubeJS shaped recipes expose their stored preview. Never assemble or sample inputs.
        String result="unsupported", grid="unknown";
        int count=0;
        if (recipe instanceof ShapedRecipe shaped && recipe.getClass()
                .getMethod("getResultItem",HolderLookup.Provider.class).getDeclaringClass()==ShapedRecipe.class) {
            grid=shaped.getWidth()+"x"+shaped.getHeight();
            var out=shaped.getResultItem(level.registryAccess());
            result=out.isEmpty()?"empty":BuiltInRegistries.ITEM.getKey(out.getItem()).toString();
            count=out.getCount();
        }
        System.out.println(PREFIX+"RECIPE id="+entry.id()+" loaded=true serializer="
                +BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer())+" grid="+grid
                +" result="+result+" count="+count+" class="+recipe.getClass().getName());
        return new Recipe(entry.id().toString(),result,count,grid);
    }

    private static String audit(ServerLevel level) throws ReflectiveOperationException {
        // Read the exact shipping map, including IDs absent on this server. Do not copy the catalog into devtest.
        var field=Class.forName("frontier.StorageCatalog").getDeclaredField("IDS");
        field.setAccessible(true);
        var catalog=(Map<?,?>)field.get(null);
        var describe=StorageSurvey.class.getDeclaredMethod("describe",BlockState.class);
        describe.setAccessible(true);
        var ids=new TreeSet<String>();
        for (var key:catalog.keySet()) ids.add((String)key);
        if (ids.isEmpty()) throw new IllegalStateException("empty storage catalog");
        var byMod=new TreeMap<String,Counts>();
        // These two integrations have no storage blocks of their own in the catalog.
        byMod.put("barrels_2012",new Counts());
        byMod.put("firmalifehardcore",new Counts());
        int missing=0,cards=0;
        for (var name:ids) {
            var id=ResourceLocation.parse(name);
            var counts=byMod.computeIfAbsent(id.getNamespace(),ignored->new Counts());
            counts.total++;
            var block=BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
            if (block==null || !id.equals(BuiltInRegistries.BLOCK.getKey(block))) {
                missing++;
                System.out.println(PREFIX+"MISSING id="+id+" resolved="
                        +(block==null?"none":BuiltInRegistries.BLOCK.getKey(block)));
                continue;
            }
            counts.matched++;
            var described=(Optional<?>)describe.invoke(null,block.defaultBlockState());
            if (described.orElse(null) instanceof StorageSurvey.Device device && device.id().equals(id)) cards++;
            else System.out.println(PREFIX+"NO_CARD id="+id);
        }
        var registered=new TreeMap<String,Integer>();
        for (var id:BuiltInRegistries.BLOCK.keySet()) registered.merge(id.getNamespace(),1,Integer::sum);
        StringBuilder others=new StringBuilder();
        for (var entry:byMod.entrySet()) {
            String mod=entry.getKey();
            var counts=entry.getValue();
            boolean loaded=ModList.get().isLoaded(mod);
            int blocks=registered.getOrDefault(mod,0);
            System.out.println(PREFIX+"MOD id="+mod+" loaded="+loaded+" registeredBlocks="+blocks
                    +" catalog="+counts+" missing="+(counts.total-counts.matched));
            if (!mod.equals("create") && !mod.equals("better_fluids") && !mod.equals("functionalstorage"))
                others.append(' ').append(mod).append('=').append(counts.total==0?Boolean.toString(loaded):counts.toString());
        }
        var item=BuiltInRegistries.ITEM.getOptional(UPGRADE).orElse(null);
        boolean exact=item!=null && UPGRADE.equals(BuiltInRegistries.ITEM.getKey(item));
        System.out.println(PREFIX+"ITEM id="+UPGRADE+" registered="+exact+" class="
                +(item==null?"none":item.getClass().getName()));
        var pack=recipe(level,RECIPE);
        var original=recipe(level,UPGRADE);
        boolean aligned=ids.size()==512 && missing==0 && cards==ids.size() && exact
                && ModList.get().isLoaded("firmalifehardcore") && ModList.get().isLoaded("barrels_2012")
                && !registered.containsKey("barrels_2012")
                && RECIPE.toString().equals(pack.id) && UPGRADE.toString().equals(pack.result)
                && pack.count==1 && "3x3".equals(pack.grid) && original.id.equals("none");
        return PREFIX+"AUDIT total="+ids.size()+" matched="+(ids.size()-missing)+" missing="+missing
                +" create="+byMod.get("create")+" better_fluids="+byMod.get("better_fluids")
                +" functionalstorage="+byMod.get("functionalstorage")+" item="+(exact?UPGRADE:"none")
                +" recipe="+pack.id+" result="+pack.result+" count="+pack.count+" grid="+pack.grid
                +" original="+original.id+" cards="+cards+" status="+(aligned?"ALIGNED":"DIFF")+others;
    }
}
