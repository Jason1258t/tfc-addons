package frontier.devtest;

import frontier.MarketCatalog;
import frontier.VisitorRules;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import static frontier.devtest.SupplyTest.require;

/** Inventory opaque recipes, then ask the live crafting manager for actual single-material results.
 * These probes do not cover mixed ingredients, machinery, components or multi-step conversion. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MarketGraph18 {
    private static final String LOG="FRONTIER GRAPH18 ";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-graph18").requires(s->s.hasPermission(4)).executes(c->{
            try {
                String line=LOG+run(c.getSource().getLevel());
                System.out.println(line);
                c.getSource().sendSuccess(()->Component.literal(line),false);
                return 1;
            } catch (Exception | AssertionError | LinkageError error) {
                String line="ASSERTFAIL "+LOG+error;
                System.out.println(line);
                c.getSource().sendFailure(Component.literal(line));
                return 0;
            }
        }));
    }

    private static String key(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static String run(ServerLevel level) throws Exception {
        var recipes=level.getRecipeManager();
        var rows=new ArrayList<String>();
        var unknown=new TreeMap<String,Integer>();
        var cash=new TreeMap<String,Integer>();
        IntegratedEconomyTest.VALUES.forEach((name,amount)->cash.put("numismatics:"+name,amount));
        var cost=new TreeMap<>(cash);
        var value=new TreeMap<>(cash);
        var catalog=MarketCatalog.bundled();
        catalog.verifyLiveStacks();
        for (String role:List.of(VisitorRules.ROLE_TRADER_SUPPLIER,VisitorRules.ROLE_TRADER_BROKER)) {
            for (var lot:catalog.plan(role,200).lots()) {
                require(lot.price()%lot.goods().count()==0,"fractional price");
                int unit=lot.price()/lot.goods().count();
                if (lot.buyback()) value.merge(lot.goods().item(),unit,Math::max);
                else cost.merge(lot.goods().item(),unit,Math::min);
            }
        }
        int errors=0, coinOutputs=0;
        for (var holder:recipes.getRecipes()) {
            var recipe=holder.value();
            String type=BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()).toString();
            String id=holder.id()+" "+type;
            try {
                var out=recipe.getResultItem(level.registryAccess());
                if (out.isEmpty() || recipe.isSpecial()) unknown.merge(type,1,Integer::sum);
                if (!out.isEmpty() && cash.containsKey(key(out))) {
                    System.out.println(LOG+"coin candidate="+id+" "+out);
                    coinOutputs++;
                }
                rows.add(id+" "+(recipe.isSpecial()?"special ":"")+key(out)+" "+out.getCount());
            } catch (RuntimeException | LinkageError error) {
                rows.add(id+" ERROR "+error.getClass().getName());
                errors++;
            }
        }
        require(!rows.isEmpty(),"no recipes");
        for (var entry:unknown.entrySet()) System.out.println(LOG+"opaque "+entry);
        int grids=0,hits=0,flags=0;
        for (var source:cost.entrySet()) for (int w=1;w<=3;w++) for (int h=1;h<=3;h++) {
            var stacks=new ArrayList<ItemStack>();
            for (int i=0;i<w*h;i++) stacks.add(SupplyTest.item(source.getKey()));
            var input=CraftingInput.of(w,h,stacks);
            grids++;
            var match=recipes.getRecipeFor(RecipeType.CRAFTING,input,level);
            if (match.isEmpty()) continue;
            var holder=match.orElseThrow();
            var out=holder.value().assemble(input,level.registryAccess());
            var remains=holder.value().getRemainingItems(input);
            int spent=source.getValue()*w*h;
            int proceeds=value.getOrDefault(key(out),0)*out.getCount();
            for (var stack:remains) proceeds+=value.getOrDefault(key(stack),0)*stack.getCount();
            String line=source.getKey()+" "+w+"x"+h+" "+holder.id()+" -> "+out+" rest="+remains
                    +" cost="+spent+" pricedOutput="+proceeds;
            System.out.println(LOG+"edge "+line);
            rows.add(line);
            if (proceeds>spent) flags++;
            hits++;
        }
        rows.sort(String::compareTo);
        var digest=MessageDigest.getInstance("SHA-256").digest(String.join("\n",rows).getBytes(StandardCharsets.UTF_8));
        String summary="recipes="+(rows.size()-hits)+" opaque="+unknown.values().stream().mapToInt(Integer::intValue).sum()
                +" errors="+errors+" coinOutputs="+coinOutputs+" grids="+grids+" hits="+hits+" flags="+flags
                +" sha="+HexFormat.of().formatHex(digest);
        require(errors==0 && flags==0 && coinOutputs==0,summary);
        return "SAMPLED "+summary;
    }
}
