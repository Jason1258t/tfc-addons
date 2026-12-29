package frontier;

import java.util.Collection;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.neoforged.neoforge.common.ItemAbilities;

/** Server-side, read-only quote for one farmer. The caller verifies the chest and assignments
 * and leaves out a replaced order. Earthworks.useTool alone performs the actual tilling. */
public final class FieldCapacity {
    private FieldCapacity() {}

    public record Quote(int fields,int beds,int added,int bedLimit,int durability,String tool) {
        public int total() { return beds+added; }
        public int careLimit() { return Math.max(WaterPlan.LIMIT,bedLimit); }
        public boolean allowed() { return total()<=bedLimit; }
        public boolean careAllowed() { return total()<=careLimit(); }
        public void require() {
            if (!allowed()) throw new IllegalArgumentException("Слишком много грядок для посева. "+summary());
        }
        public void requireCare() {
            if (!careAllowed()) throw new IllegalArgumentException("Слишком много грядок для ухода. "+summary());
        }
        public String summary() {
            String equipment=switch (bedLimit) {
                case 8 -> "Без мотыги";
                case 36 -> "Медная мотыга";
                case 72 -> "Бронзовая мотыга";
                case 108 -> "Железная мотыга";
                case 144 -> "Стальная мотыга";
                default -> "Мотыга";
            };
            return equipment+" · грядок "+beds+" + "+added+" = "+total()
                    +" · посев до "+bedLimit+" · уход до "+careLimit();
        }
    }

    /** Fields are reported for information. The workload is the union of actual beds,
     * never the outline, the valve, or another charge for tending a planted bed. */
    public static Quote quote(Container chest,Collection<? extends Collection<BlockPos>> assigned,
                              Collection<BlockPos> proposed) {
        var occupied=new HashSet<BlockPos>();
        int fields=0;
        for (var field:assigned) {
            if (!field.isEmpty()) fields++;
            for (var p:field) occupied.add(p.immutable());
        }
        int beds=occupied.size();
        for (var p:proposed) occupied.add(p.immutable());
        int limit=8,remaining=0;
        String best="";
        // Same work slots and ability as FieldGround.slot and Earthworks. No stacking of bonuses.
        for (int i=2;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (stack.getCount()!=1 || !stack.canPerformAction(ItemAbilities.HOE_TILL)) continue;
            int max=stack.getMaxDamage(),damage=stack.getDamageValue();
            if (max<0 || damage<0 || max>0 && damage>=max) continue;
            String id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            int capacity=limit(id);
            if (capacity>limit || capacity==limit && max-damage>remaining) {
                best=id;
                limit=capacity;
                remaining=max-damage;
            }
        }
        return new Quote(fields,beds,occupied.size()-beds,limit,remaining,best);
    }

    // Exact ids from TFC 4.2.9 minecraft:hoes and TFCTiers. Other usable hoes get the basic tier.
    static int limit(String id) {
        return switch (id) {
            case "tfc:metal/hoe/copper" -> 36;
            case "tfc:metal/hoe/bronze","tfc:metal/hoe/bismuth_bronze","tfc:metal/hoe/black_bronze" -> 72;
            case "tfc:metal/hoe/wrought_iron" -> 108;
            case "tfc:metal/hoe/steel","tfc:metal/hoe/black_steel","tfc:metal/hoe/blue_steel",
                    "tfc:metal/hoe/red_steel" -> 144;
            default -> 16;
        };
    }
}
