package tfc.destroy.extras.devtest;

import com.simibubi.create.content.kinetics.press.PressingRecipe;
import ee.extras.pcb.PcbItems;
import ee.extras.pcb.PcbTopology;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MenuConstructor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import tfc.destroy.extras.DestroyExtras;

/** B2. Separate board controls from the five batches made with the cheapest foil input. */
final class ScrapCraftTest {
    private static final String SCRAP = "destroy_extras:electronic_scrap";
    static final BlockPos TABLE = new BlockPos(4, -49, 39);
    private final ServerLevel level;
    private final FakePlayer player;
    private final Consumer<String> log;

    ScrapCraftTest(ServerLevel level, Consumer<String> log) {
        this.level = level;
        this.log = log;
        player = FakePlayerFactory.getMinecraft(level);
        player.setPos(TABLE.getX(), TABLE.getY(), TABLE.getZ() + 1);
    }

    static void require(boolean valid, String label) {
        if (!valid) throw new IllegalStateException(label);
    }

    static ItemStack stack(String name, int count) {
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(name));
        var result = new ItemStack(item, count);
        require(!result.isEmpty(), name);
        return result;
    }

    private ItemStack take(AbstractContainerMenu menu, String output, int amount) {
        var slot = menu.getSlot(0);
        require(slot.mayPickup(player) && slot.getItem().is(stack(output, 1).getItem())
            && slot.getItem().getCount() == amount, output + " got " + slot.getItem());
        var result = slot.remove(amount);
        slot.onTake(player, result);
        require(result.getCount() == amount, "taken " + result);
        return result;
    }

    private ItemStack craft(String path, List<ItemStack> items, String output) {
        var result = takeCraft(DestroyExtras.rl("survival/" + path), items, output, 1);
        require(result.get(PcbItems.PCB_TOPOLOGY.get()) == null, "pattern on output");
        return result;
    }

    ItemStack takeCraft(ResourceLocation id, List<ItemStack> items, String output, int count) {
        var manager = level.getRecipeManager();
        var input = CraftingInput.of(items.size() > 3 ? 3 : items.size(), items.size() > 3 ? 3 : 1, items);
        var matches = manager.getRecipesFor(RecipeType.CRAFTING, input, level);
        require(matches.size() == 1 && matches.getFirst().id().equals(id), id + " matches=" + matches);
        var menu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(level, TABLE));
        for (int i = 0; i < items.size(); i++) menu.getSlot(i + 1).set(items.get(i));
        menu.slotsChanged(menu.getSlot(1).container);
        for (int i = 0; i < items.size(); i++)
            require(ItemStack.matches(menu.getSlot(i + 1).getItem(), items.get(i)), "preview " + id);
        var result = take(menu, output, count);
        for (int i = 0; i <= 9; i++) require(menu.getSlot(i).getItem().isEmpty(), "remaining " + id + "/" + i);
        return result;
    }

    void boards() {
        level.setBlockAndUpdate(TABLE, Blocks.CRAFTING_TABLE.defaultBlockState());
        var pos = TABLE.east(2);
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        var barrel = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
        for (String id : List.of("control_board_l1", "l2_board", "l3_board", "l2_etched_board", "l3_etched_board")) {
            int layers = id.contains("l3") ? 3 : id.contains("l2") ? 2 : 1;
            var board = stack("ee_extras:" + id, 1);
            var pattern = PcbTopology.create(layers);
            for (int i = 0; i < 16; i++) PcbTopology.set(pattern, 0, 16 * layers + i,
                i == 0 || i == 15 ? PcbTopology.TERMINAL : i <= (1 << layers) ? PcbTopology.COMPONENT : PcbTopology.TRACE);
            require(PcbTopology.validate(pattern) == null, "invalid " + id);
            PcbTopology.attach(board, pattern);
            var before = board.copy();
            require(barrel.insertItem(0, board, false).isEmpty(), "store " + id);
            var moved = barrel.extractItem(0, 1, false);
            var restored = ItemStack.parse(level.registryAccess(), moved.save(level.registryAccess())).orElseThrow();
            require(ItemStack.matches(before, moved) && ItemStack.matches(before, restored), "transfer " + id);
            var menu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(level, TABLE));
            menu.getSlot(1).set(restored);
            menu.slotsChanged(menu.getSlot(1).container);
            require(menu.getSlot(0).getItem().is(DestroyExtras.ELECTRONIC_SCRAP.get()), "preview " + id);
            var cancelled = menu.getSlot(1).remove(1);
            require(ItemStack.matches(before, cancelled), "cancel " + id);
            int hash = cancelled.get(PcbItems.PCB_TOPOLOGY.get()).hashCode();
            var scrap = craft("scrap_" + id, List.of(cancelled), SCRAP);
            log.accept("survival/scrap_" + id + " unique=1 topology="
                + before.get(PcbItems.PCB_TOPOLOGY.get()).hashCode() + "/" + hash
                + " barrel+NBT+cancel=ok explicit=" + scrap.getCount() + " remains=0");
        }
    }

    private ItemStack foil() {
        var press = (PressingRecipe) level.getRecipeManager().byKey(
            ResourceLocation.parse("ee_extras:survival/copper_foil")).orElseThrow().value();
        var input = new SingleRecipeInput(stack("create:copper_sheet", 1));
        require(press.matches(input, level), "foil input");
        var result = press.assemble(input, level.registryAccess());
        require(result.getCount() == 2 && result.is(stack("ee_extras:copper_foil", 1).getItem()), "foil " + result);
        return result;
    }

    // More Red is provided by the snapshot only. Use its server menu without adding a game dependency.
    private ItemStack solder() throws ReflectiveOperationException {
        var pos = TABLE.west(2);
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("morered:soldering_table")).defaultBlockState());
        var type = Class.forName("commoble.morered.soldering.SolderingMenu");
        var provider = (MenuConstructor) type.getMethod("getServerContainerProvider", BlockPos.class).invoke(null, pos);
        var inv = player.getInventory();
        require(inv.isEmpty(), "occupied test inventory");
        var menu = provider.createMenu(2, inv, player);
        require(menu.stillValid(player), "solder table");
        var foils = foil();
        for (int i = 1; i < 5; i++) foils.grow(foil().getCount());
        inv.setItem(0, foils);
        inv.setItem(1, stack("tfc:powder/graphite", 20));
        inv.setItem(2, stack("morered:stone_plate", 10));
        type.getMethod("onPlayerChoseRecipe", ResourceLocation.class).invoke(menu,
            ResourceLocation.parse("ee_extras:survival/resistor"));
        var all = take(menu, "ee_extras:resistor", 4);
        for (int i = 1; i < 10; i++) all.grow(take(menu, "ee_extras:resistor", 4).getCount());
        require(all.getCount() == 40 && inv.isEmpty() && !menu.getSlot(0).hasItem(), "solder balance");
        log.accept("pressRecipe=5x2 solderMenu=10x4 foil=10 graphite=20 stone_plate=10 remains=0");
        return all;
    }

    List<ItemStack> components() throws ReflectiveOperationException {
        var tag = TagKey.create(Registries.ITEM, DestroyExtras.rl("electronic_components"));
        var names = BuiltInRegistries.ITEM.getTagOrEmpty(tag);
        var actual = java.util.stream.StreamSupport.stream(names.spliterator(), false)
            .map(h -> BuiltInRegistries.ITEM.getKey(h.value()).toString()).collect(Collectors.toSet());
        require(actual.equals(Set.of("ee_extras:resistor", "ee_extras:capacitor", "ee_extras:inductor",
            "ee_extras:connector", "ee_extras:silicon_diode", "ee_extras:transistor",
            "ee_extras:basic_ic", "ee_extras:advanced_ic")), "components " + actual);
        var all = solder();
        var scrap = new ArrayList<ItemStack>();
        for (int i = 0; i < 5; i++) {
            var cells = new ArrayList<ItemStack>();
            for (int j = 0; j < 8; j++) cells.add(all.split(1));
            cells.add(ItemStack.EMPTY);
            if (i == 0) {
                var shortGrid = new ArrayList<>(cells);
                shortGrid.set(7, ItemStack.EMPTY);
                var recipe = level.getRecipeManager().byKey(DestroyExtras.rl("survival/scrap_components")).orElseThrow().value();
                require(recipe instanceof net.minecraft.world.item.crafting.CraftingRecipe r
                    && !r.matches(CraftingInput.of(3, 3, shortGrid), level), "seven resistors");
            }
            scrap.add(craft("scrap_components", cells, SCRAP));
        }
        require(all.isEmpty(), "unspent components");
        log.accept("survival/scrap_components tag=8 seven=reject unique=1 40->5 remains=0");
        return scrap;
    }

    ItemStack brick(ItemStack tailings) {
        return craft("stabilized_tailings_brick", List.of(tailings, stack("tfc:mortar", 1)), "tfc:alabaster_brick");
    }
}
