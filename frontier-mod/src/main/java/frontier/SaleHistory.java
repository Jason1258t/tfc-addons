package frontier;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.component.DataComponentPredicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import org.jetbrains.annotations.Nullable;

/** One qualifying player sale per category, independent of the current visitor list and turnover. */
final class SaleHistory {
    // Trial growth rule for the six player_sells lots in the bundled catalog.
    private static final Map<String,String> GROUPS=Map.of(
            "tfc:rope","textiles", "tfc:wool_cloth","textiles", "tfc:metal/ingot/copper","metal",
            "tfc:wood/planks/oak","wood", "tfc:treated_hide","leather", "tfc:powder/flux","minerals");
    private static final int LIMIT=Set.copyOf(GROUPS.values()).size();
    private final Map<String,Proof> first=new LinkedHashMap<>();
    Set<String> categories() { return Set.copyOf(first.keySet()); }

    static UUID marker(UUID npc,String lot) {
        return UUID.nameUUIDFromBytes(("frontier:market_trade/"+npc+"/"+lot).getBytes(StandardCharsets.UTF_8));
    }

    record Proof(UUID npc,String role,int size,int slot,UUID action,int uses) {
        /** The fixed visit has six, seven or eight offers even if turnover crosses a threshold mid-visit. */
        @Nullable MarketCatalog.Lot resolve() {
            if (!VisitorRules.isTrader(role) || slot<0 || slot>=size || uses<=0 || npc==null) return null;
            long tierStart=switch (size) {
                case 6 -> 0;
                case 7 -> MarketRules.LEVEL_2_THRESHOLD;
                case 8 -> MarketRules.LEVEL_3_THRESHOLD;
                default -> -1;
            };
            if (tierStart<0) return null;
            var plan=MarketCatalog.bundled().plan(role,tierStart);
            if (plan.lots().size()!=size) return null;
            var lot=plan.lots().get(slot);
            if (!lot.buyback() || !GROUPS.containsKey(lot.goods().item()) || uses>lot.maxUses(plan.tier())
                    || !marker(npc,lot.id()).equals(action)) return null;
            return lot;
        }

        boolean matches(MarketCatalog.Lot lot,MerchantOffer actual) {
            var expected=lot.makeOffer(size-6);
            var cost=actual.getItemCostA();
            var wanted=expected.getItemCostA();
            return actual.getUses()==uses && actual.getMaxUses()==expected.getMaxUses()
                    && actual.getItemCostB().isEmpty() && actual.getCostB().isEmpty()
                    && cost.item().equals(wanted.item()) && cost.count()==wanted.count()
                    // Easy NPC 7.20 TradingUtils.getItemCost rebuilds a predicate from
                    // the item's added components (e.g. TFC heat on a new copper ingot).
                    // Derive the only alternate form from the catalogue, never the offered stack.
                    && (cost.components().equals(wanted.components())
                        || cost.components().equals(DataComponentPredicate.allOf(
                                expected.getBaseCostA().getComponentsPatch().split().added())))
                    && ItemStack.matches(actual.getBaseCostA(),expected.getBaseCostA())
                    && ItemStack.matches(actual.getCostA(),expected.getCostA())
                    && ItemStack.matches(actual.getResult(),expected.getResult());
        }

        CompoundTag save() {
            var row=new CompoundTag();
            row.putUUID("Npc",npc);
            row.putString("Role",role);
            row.putInt("Size",size);
            row.putInt("Slot",slot);
            row.putUUID("Action",action);
            row.putInt("Uses",uses);
            return row;
        }
    }

    /** Called only after ON_TRADE identity, live visit and the existing per-offer watermark have passed. */
    void completed(UUID npc,String role,int slot,UUID action,int uses,List<MerchantOffer> offers) {
        try {
            var proof=new Proof(npc,role,offers.size(),slot,action,uses);
            var lot=proof.resolve();
            if (lot!=null && proof.matches(lot,offers.get(slot)))
                first.putIfAbsent(GROUPS.get(lot.goods().item()),proof);
        } catch (RuntimeException | LinkageError unavailable) {
            // The original turnover receipt must survive an unavailable growth catalog or malformed stack.
            org.slf4j.LoggerFactory.getLogger("frontier").warn("Sale category unavailable: {}",unavailable.toString());
        }
    }

    void save(CompoundTag root,long book,@Nullable UUID owner) {
        if (owner==null || first.isEmpty()) return;
        var tag=new CompoundTag();
        tag.putInt("Version",1);
        tag.putLong("Book",book);
        tag.putUUID("Owner",owner);
        var rows=new ListTag();
        first.forEach((category,proof)->{
            var row=proof.save();
            row.putString("Category",category);
            rows.add(row);
        });
        tag.put("Sales",rows);
        root.put("SaleHistory",tag);
    }

    void load(CompoundTag root,long book,@Nullable UUID owner) {
        first.clear();
        // Pre-D3 turnover and active receipt counters carry no proof of the traded goods or direction.
        if (owner==null || !root.contains("SaleHistory",Tag.TAG_COMPOUND)) return;
        var tag=root.getCompound("SaleHistory");
        if (!tag.contains("Version",Tag.TAG_INT) || tag.getInt("Version")!=1
                || !tag.contains("Book",Tag.TAG_LONG) || tag.getLong("Book")!=book
                || !tag.hasUUID("Owner") || !owner.equals(tag.getUUID("Owner"))) return;
        var rows=tag.getList("Sales",Tag.TAG_COMPOUND);
        if (rows.size()>LIMIT) return;
        for (var raw:rows) {
            var row=(CompoundTag)raw;
            if (!row.hasUUID("Npc") || !row.hasUUID("Action") || !row.contains("Slot",Tag.TAG_INT)
                    || !row.contains("Size",Tag.TAG_INT) || !row.contains("Uses",Tag.TAG_INT)) continue;
            var proof=new Proof(row.getUUID("Npc"),row.getString("Role"),row.getInt("Size"),row.getInt("Slot"),
                    row.getUUID("Action"),row.getInt("Uses"));
            try {
                var lot=proof.resolve();
                String category=row.getString("Category");
                if (lot!=null && category.equals(GROUPS.get(lot.goods().item()))
                        && first.values().stream().noneMatch(p->p.npc.equals(proof.npc)
                        && (!p.role.equals(proof.role) || p.size!=proof.size)))
                    first.putIfAbsent(category,proof);
            } catch (RuntimeException | LinkageError unavailable) {
                org.slf4j.LoggerFactory.getLogger("frontier").warn("Sale history unavailable: {}",unavailable.toString());
            }
        }
    }
}
