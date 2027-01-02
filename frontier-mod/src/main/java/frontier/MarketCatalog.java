package frontier;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;

/** Bundled, immutable audited MVP catalogue. Fails before any visitor or coin is created. */
public final class MarketCatalog {
    public static final String RESOURCE = "/data/frontier/market/catalog.json";
    private static final Map<String,Integer> COINS = Map.of("numismatics:spur",1,"numismatics:bevel",8,
            "numismatics:sprocket",16,"numismatics:cog",64);
    private static final Set<String> ROLES = Set.of("supplier","broker");
    private static volatile MarketCatalog cached;
    public record StackSpec(String item, int count) {
        public StackSpec {
            if (ResourceLocation.tryParse(item)==null || count<1 || count>64) throw new IllegalArgumentException("invalid stack " + item);
        }
        Item resolve() {
            Item actual = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(item)).orElseThrow(() -> new IllegalArgumentException("missing market item " + item));
            if (actual == Items.AIR || count > actual.getDefaultInstance().getMaxStackSize()) throw new IllegalArgumentException("invalid live stack " + item + " x" + count);
            return actual;
        }
        ItemCost cost() { return new ItemCost(resolve(), count); }
        ItemStack stack() { return new ItemStack(resolve(), count); }
    }
    public record Lot(String id, String slot, String role, boolean buyback, int minTier, int price, StackSpec goods,
            List<StackSpec> payments, StackSpec result, List<Integer> uses) {
        public Lot { payments=List.copyOf(payments); uses=List.copyOf(uses); }
        int maxUses(int tier) { return uses.get(tier); }
        MerchantOffer makeOffer(int tier) {
            var cost=payments.getFirst().cost();
            var second=payments.size()==2 ? Optional.of(payments.get(1).cost()) : Optional.<ItemCost>empty();
            return new MerchantOffer(cost, second, result.stack(), maxUses(tier), 0, 0f);
        }
    }
    public record VisitPlan(String version, String role, int tier, List<Lot> lots, int buybackBudget) {
        public VisitPlan { lots=List.copyOf(lots); }
        public List<MerchantOffer> createOffers() {
            return lots.stream().map(lot -> lot.makeOffer(tier)).toList();
        }
    }
    private final String version;
    private final List<Lot> lots;
    private final Map<String,List<Integer>> budgets;
    private MarketCatalog(String version, List<Lot> lots, Map<String,List<Integer>> budgets) {
        this.version=version; this.lots=List.copyOf(lots); this.budgets=Map.copyOf(budgets);
    }
    public static MarketCatalog bundled() {
        var current=cached;
        if(current!=null) return current;
        synchronized(MarketCatalog.class) {
            if(cached==null) {
                try(var in=MarketCatalog.class.getResourceAsStream(RESOURCE)) {
                    if(in==null) throw new IllegalStateException("missing market catalog");
                    cached=parse(JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject());
                } catch(java.io.IOException e) { throw new IllegalStateException("catalog read failed",e); }
            }
            return cached;
        }
    }
    static MarketCatalog parse(JsonObject root) {
        require("frontier-market-catalog/v1".equals(str(root,"schema")),"schema");
        String version=str(root,"catalogVersion"); require(!version.isBlank(),"version");
        var levels=root.getAsJsonObject("levels"); require("completedDeals".equals(str(levels,"metric")),"metric");
        var thresholds=levels.getAsJsonArray("thresholds"); require(thresholds.size()==3,"thresholds");
        for(int i=0;i<3;i++){var r=thresholds.get(i).getAsJsonObject(); require(num(r,"tier")==i && num(r,"minCompletedDeals")==new int[]{0,50,200}[i],"threshold");}
        var visit=root.getAsJsonObject("visitPolicy"); require("nextUniqueVisitorOnly".equals(str(visit,"replenish")) && "restoreSnapshotNoRestock".equals(str(visit,"restart")) && visit.get("tierCapturedAtVisitStart").getAsBoolean(),"visit policy");
        var budgets=new HashMap<String,List<Integer>>();
        for(String role:ROLES) {
            var row=root.getAsJsonObject("roles").getAsJsonObject(role);
            require(("frontier:easy_npc/preset/trader_"+role+".npc.snbt").equals(str(row,"preset")),"preset");
            budgets.put(role,ints(root.getAsJsonObject("roleVisits").getAsJsonObject(role).getAsJsonArray("buybackBudgetSpurByTier")));
        }
        List<Lot> lots=new ArrayList<>(); Set<String> ids=new HashSet<>(), slots=new HashSet<>();
        for(var element:root.getAsJsonArray("lots")) {
            var row=element.getAsJsonObject(); String id=str(row,"id"),slot=str(row,"slot"),role=str(row,"role");
            require(ROLES.contains(role) && slot.matches(role+"_[1-8]") && ids.add(id) && slots.add(slot),"lot identity");
            var direction=str(row,"direction"); require(direction.equals("player_sells")||direction.equals("player_buys"),"direction");
            boolean buyback=direction.equals("player_sells"); int min=num(row,"minTier"),price=num(row,"priceSpur");
            require(min>=0&&min<=2&&price>0&&price<=64,"tier or price");
            var goods=stack(row.getAsJsonObject("item")); require(!goods.item.startsWith("numismatics:"),"currency not merchandise");
            var payments=stacks(row.getAsJsonArray("paymentStacks")); var results=stacks(row.getAsJsonArray("resultStacks"));
            require(results.size()==1 && payments.size()>=1&&payments.size()<=2,"trade stack count");
            var result=results.getFirst();
            if(buyback) require(payments.equals(List.of(goods)) && coinValue(result)==price,"buyback shape/value");
            else require(result.equals(goods) && payments.stream().mapToInt(MarketCatalog::coinValue).sum()==price,"sale shape/value");
            var uses=ints(row.getAsJsonArray("maxUsesByTier"));
            for(int t=0;t<3;t++) require((t<min?uses.get(t)==0:uses.get(t)>0&&uses.get(t)<=4) && (t==0||uses.get(t)>=uses.get(t-1)),"uses");
            lots.add(new Lot(id,slot,role,buyback,min,price,goods,payments,result,uses));
        }
        require(lots.size()==16,"16 lots");
        for(int tier=0;tier<3;tier++) {
            final int t=tier; require(lots.stream().filter(l->l.minTier<=t).count()==12+2*t,"tier availability");
            for(String role:ROLES) {
                require(lots.stream().filter(l->l.role.equals(role)).count()==8,"role slots");
                int spend=lots.stream().filter(l->l.role.equals(role)&&l.buyback).mapToInt(l->l.price*l.maxUses(t)).sum();
                require(spend==budgets.get(role).get(t),"budget mismatch " + role);
            }
            for(Lot buy:lots) for(Lot sell:lots) if(buy.buyback&&!sell.buyback&&buy.minTier<=t&&sell.minTier<=t&&buy.goods.item.equals(sell.goods.item))
                require((long)buy.price*sell.goods.count*100 <= (long)sell.price*buy.goods.count*65,"direct same-item arbitrage");
        }
        return new MarketCatalog(version,lots,budgets);
    }
    public VisitPlan plan(String visitorRole,long deals) {
        String role=visitorRole.equals(VisitorRules.ROLE_TRADER_SUPPLIER)?"supplier":visitorRole.equals(VisitorRules.ROLE_TRADER_BROKER)?"broker":"";
        require(ROLES.contains(role),"not a market trader");
        int tier=MarketRules.tradeLevel(deals)-1;
        return new VisitPlan(version,role,tier,lots.stream().filter(l->l.role.equals(role)&&l.minTier<=tier).toList(),budgets.get(role).get(tier));
    }
    /** Validate ALL catalog item IDs and actual stack sizes before permitting any lot, including later tiers. */
    public void verifyLiveStacks() { for(Lot lot:lots) { lot.goods.resolve(); lot.payments.forEach(StackSpec::resolve); lot.result.resolve(); } }
    private static int coinValue(StackSpec stack) { Integer value=COINS.get(stack.item); require(value!=null,"non-MVP currency"); return value*stack.count; }
    private static StackSpec stack(JsonObject o){return new StackSpec(str(o,"id", "item"),num(o,"count"));}
    private static List<StackSpec> stacks(JsonArray a){List<StackSpec> r=new ArrayList<>();for(var e:a)r.add(stack(e.getAsJsonObject()));return List.copyOf(r);}
    private static List<Integer> ints(JsonArray a){require(a.size()==3,"three tiers");List<Integer> r=new ArrayList<>();for(var e:a){require(e.isJsonPrimitive()&&e.getAsJsonPrimitive().isNumber(),"number");r.add(e.getAsBigDecimal().intValueExact());}return List.copyOf(r);}
    private static String str(JsonObject o,String key){require(o.has(key)&&o.get(key).isJsonPrimitive()&&o.get(key).getAsJsonPrimitive().isString(),"string "+key);return o.get(key).getAsString();}
    private static String str(JsonObject o,String first,String second){return str(o,o.has(first)?first:second);}
    private static int num(JsonObject o,String key){require(o.has(key)&&o.get(key).isJsonPrimitive()&&o.get(key).getAsJsonPrimitive().isNumber(),"number "+key);return o.get(key).getAsBigDecimal().intValueExact();}
    private static void require(boolean value,String label){if(!value)throw new IllegalArgumentException("market catalog rejected: "+label);}
}
