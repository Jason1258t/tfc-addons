package research.food;

import java.io.*;
import java.util.*;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.dries007.tfc.common.blockentities.*;
import net.dries007.tfc.common.component.food.FoodCapability;
import net.dries007.tfc.common.blocks.crop.CropBlock;
import net.dries007.tfc.common.blocks.devices.FirepitBlock;
import net.dries007.tfc.common.blocks.devices.BarrelBlock;
import net.dries007.tfc.util.calendar.Calendars;
import net.dries007.tfc.common.entities.livestock.*;
import net.dries007.tfc.common.recipes.*;

// Compiled separately. No registration of recipes, blocks or items.
@Mod("foodprobe")
public final class FoodProbe {
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final String CARROT = "tfc:food/carrot", CABBAGE = "tfc:food/cabbage";
    private ServerLevel level;
    private FakePlayer player;
    private PotBlockEntity pot;
    private PrintWriter out;
    private int tick;
    private BarrelBlockEntity sealed;
    private final boolean empty = Boolean.getBoolean("frontier.f0.empty");

    public FoodProbe() {
        if (Boolean.getBoolean("frontier.f0.disposable")) NeoForge.EVENT_BUS.addListener(this::post);
    }

    private ItemStack item(String id) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)));
        if (stack.isEmpty()) throw new IllegalArgumentException(id);
        return stack;
    }

    private BlockPos fixture(int x, String block) {
        var pos = new BlockPos(x, 90, 4);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse(block)).defaultBlockState());
        player.setPos(x + 0.5, 90, 5.5);
        return pos;
    }

    private void use(BlockPos pos, String id) {
        player.setPos(pos.getX() + 0.5, 90, pos.getZ() + 1.5);
        var held = item(id);
        player.setItemInHand(HAND, held);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var result = player.gameMode.useItemOn(player, level, held, HAND, hit);
        out.println("use " + id + " " + result + " damage=" + held.getDamageValue() + " hand=" +
            player.getMainHandItem() + " target=" + level.getBlockState(pos) + " above=" + level.getBlockState(pos.above()));
    }

    private void manager() {
        var manager = level.getRecipeManager();
        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        out.println("recipes " + manager.getRecipes().size());
        for (String id : List.of("tfc:pot/soup_3", "tfc:pot/soup_4", "tfc:pot/soup_5",
                "tfc:barrel/curdled_milk", "tfc:barrel/milk_vinegar", "tfc:barrel/food/cheese",
                "firmalife:barrel_instant_fluid/milk_vinegar", "firmalife:barrel_sealed/curdled_milk",
                "firmalife:barrel_sealed/food/milk_curd", "firmalife:crafting/cheesecloth",
                "firmalife:barrel_sealed/gouda_wheel", "tfc:crafting/wooden_bucket",
                "tfc:knapping/ceramic/unfired_pot", "tfc:heating/ceramic/pot",
                "tfc:knapping/ceramic/unfired_bowl", "tfc:heating/ceramic/bowl", "tfc:crafting/firestarter",
                "firmalife:crafting/climate_station", "tfc:loom/wool_cloth", "tfc:crafting/wood/barrel/oak",
                "tfc:crafting/stone/hoe/igneous_extrusive", "tfc:crafting/stone/knife/igneous_extrusive")) {
            var holder = manager.byKey(ResourceLocation.parse(id));
            out.println(id + " " + holder.map(h -> Recipe.CODEC.encodeStart(ops, h.value()).getOrThrow().toString()).orElse("absent"));
        }
    }

    private void milk() {
        var cow = (DairyAnimal) BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("tfc:cow")).create(level);
        cow.setPos(4, 90, 4);
        level.addFreshEntity(cow);
        cow.setGender(Gender.FEMALE);
        cow.setOldTick(-1);
        cow.setBirthTick(-10000000);
        cow.setProducedTick(-24001);
        cow.setFamiliarity(0.3f);
        player.setPos(4, 90, 5);
        for (var id : List.of("tfc:ceramic/bowl", "tfc:wooden_bucket")) {
            player.setItemInHand(HAND, item(id));
            out.println("cow " + cow.getAgeType() + " ready=" + cow.isReadyForAnimalProduct() +
                " " + id + " " + player.interactOn(cow, HAND) + " cd=" + cow.getProductsCooldown() +
                " uses=" + cow.getUses() + " held=" + player.getMainHandItem().saveOptional(level.registryAccess()));
            if (cow.getProductsCooldown() > 0) {
                var barrel = fixture(5, "tfc:wood/barrel/oak");
                var filled = player.getMainHandItem();
                var hit = new BlockHitResult(Vec3.atCenterOf(barrel), Direction.UP, barrel, false);
                var result = player.gameMode.useItemOn(player, level, filled, HAND, hit);
                var entity = (BarrelBlockEntity) level.getBlockEntity(barrel);
                out.println("pour " + result + " hand=" + player.getMainHandItem().saveOptional(level.registryAccess())
                    + " barrel=" + entity.getInventory().serializeNBT(level.registryAccess()));
                break;
            }
        }
        player.setPos(4, 90, 5);
        player.setItemInHand(HAND, item("tfc:wooden_bucket"));
        out.println("repeat " + player.interactOn(cow, HAND) + " cd=" + cow.getProductsCooldown()
            + " uses=" + cow.getUses() + " held=" + player.getMainHandItem().saveOptional(level.registryAccess()));
        cow.discard();
    }

    private void barrel(int x, String recipe, String fluid, int mb, String ingredient, int count) {
        var pos = fixture(x, "tfc:wood/barrel/oak");
        var inv = ((BarrelBlockEntity) level.getBlockEntity(pos)).getInventory();
        var r = (BarrelRecipe) level.getRecipeManager().byKey(ResourceLocation.parse("firmalife:barrel_sealed/" + recipe)).orElseThrow().value();
        var filled = inv.fill(new FluidStack(BuiltInRegistries.FLUID.get(ResourceLocation.parse(fluid)), mb), FluidAction.EXECUTE);
        var rest = inv.insertItem(BarrelBlockEntity.SLOT_ITEM, item(ingredient).copyWithCount(count), false);
        out.println("assembly " + recipe + " fill=" + filled + " rest=" + rest + " matches=" + r.matches(inv));
        if (r.matches(inv)) r.assembleOutputs(inv); // deliberately skips elapsed time
        out.println("result " + inv.serializeNBT(level.registryAccess()));
    }

    private void startSealedBarrel() {
        var pos = fixture(13, "tfc:wood/barrel/oak");
        sealed = (BarrelBlockEntity) level.getBlockEntity(pos);
        var inv = sealed.getInventory();
        var fluid = BuiltInRegistries.FLUID.get(ResourceLocation.parse("tfc:curdled_milk"));
        inv.fill(new FluidStack(fluid, 4000), FluidAction.EXECUTE);
        inv.insertItem(BarrelBlockEntity.SLOT_ITEM, item("firmalife:cheesecloth").copyWithCount(4), false);
        BarrelBlock.toggleSeal(level, pos, sealed.getBlockState());
        measureBarrel();
    }

    private void measureBarrel() {
        out.println("sealed tick=" + tick + " tfc=" + Calendars.SERVER.getTicks() +
            " block=" + sealed.getBlockState() + " " + sealed.getInventory().serializeNBT(level.registryAccess()));
    }

    private final BlockPos cellar = new BlockPos(8, 90, 11);

    private void placeWheel() {
        var bricks = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("firmalife:sealed_bricks"));
        if (bricks == Blocks.AIR) throw new IllegalStateException("missing wall");
        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 3; y++) {
                for (int z = -2; z <= 2; z++) {
                    if (Math.abs(x)==2 || Math.abs(z)==2 || y==-1 || y==3)
                        level.setBlockAndUpdate(cellar.offset(x, y, z), bricks.defaultBlockState());
                }
            }
        }
        use(cellar.below(), "firmalife:gouda_wheel");
    }

    private void kitchen() {
        var pos = fixture(2, "tfc:firepit");
        use(pos, "tfc:ceramic/pot");
        if (!(level.getBlockEntity(pos) instanceof PotBlockEntity)) {
            out.println("fixture fallback to direct pot");
            fixture(2, "tfc:pot");
        }
        pot = (PotBlockEntity) level.getBlockEntity(pos);
        level.setBlockAndUpdate(pos.above(4), Blocks.STONE.defaultBlockState()); // rain cover
        var inv = pot.getInventory();
        var r = (SoupPotRecipe) level.getRecipeManager().byKey(ResourceLocation.parse("tfc:pot/soup_3")).orElseThrow().value();
        var water = new FluidStack(net.minecraft.world.level.material.Fluids.WATER, 1000);
        out.println("water " + inv.fill(water, FluidAction.EXECUTE));
        inv.insertItem(4, item(CARROT), false);
        inv.insertItem(5, item(CARROT), false);
        inv.insertItem(6, FoodCapability.setRotten(item(CABBAGE)), false);
        out.println("rotten matches=" + r.matches(inv, level) + " " + inv.serializeNBT(level.registryAccess()));
        inv.extractItem(6, 1, false);
        inv.insertItem(6, item(CABBAGE), false);
        out.println("fresh matches=" + r.matches(inv, level) + " hot300=" + r.isHotEnough(300) +
            " hot301=" + r.isHotEnough(301) + " noFuelLight=" + pot.light(pot.getBlockState()));
        out.println("before " + inv.serializeNBT(level.registryAccess()));
        out.println("selected " + level.getRecipeManager().getRecipeFor(
            net.dries007.tfc.common.recipes.TFCRecipeTypes.POT.get(), inv, level).orElseThrow().id());
    }

    private void inspect() {
        out.println("cellar " + level.getBlockState(cellar));
        out.println("clock tfc=" + Calendars.SERVER.getTicks() + " calendar=" + Calendars.SERVER.getCalendarTicks());
        out.println("tick=" + tick + " temperature=" + pot.getTemperature() + " progress=" + pot.getBoilingTicks() +
            " output=" + pot.getOutput());
    }

    private void test(String name, Runnable action) {
        try { action.run(); }
        catch (Throwable t) { out.println("ERROR " + name); t.printStackTrace(out); }
        out.flush();
    }

    private void post(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (tick < 0) return;
        try {
            if (++tick == 1) {
                out = new PrintWriter(new FileWriter("observations.txt"), true);
                level = server.overworld();
                level.setChunkForced(0, 0, true);
                player = FakePlayerFactory.getMinecraft(level);
                // Match TFC GameTestServer's presence flag. No skipForwardBy or recipe acceleration.
                if (!empty) Calendars.SERVER.setPlayersLoggedOn(true);
                out.println("presence simulated=" + !empty + " tfc=" + Calendars.SERVER.getTicks());
                test("manager", this::manager);
                test("field", () -> {
                    for (String crop : List.of("carrot", "cabbage")) {
                        var pos = fixture(crop.equals("carrot") ? 6 : 8, "tfc:dirt/mollisol");
                        use(pos, "tfc:stone/hoe/igneous_extrusive");
                        use(pos, "tfc:seeds/" + crop);
                        var plant = (CropBlock) level.getBlockState(pos.above()).getBlock();
                        var range = plant.getClimateRange();
                        out.println("climate " + crop + " " + range + " valid27=" + range.checkBoth(40, 27, false)
                            + " valid28=" + range.checkBoth(40, 28, false));
                    }
                });
                test("milk", this::milk);
                test("rennet", () -> barrel(9, "curdled_milk", "minecraft:milk", 4000, "firmalife:rennet", 2));
                test("cloth", () -> barrel(10, "food/milk_curd", "tfc:curdled_milk", 4000, "firmalife:cheesecloth", 4));
                test("wheel", () -> barrel(11, "gouda_wheel", "tfc:salt_water", 1000, "firmalife:food/milk_curd", 3));
                test("cut", () -> {
                    var pos = fixture(12, "firmalife:gouda_wheel");
                    use(pos, "minecraft:stick");
                    use(pos, "tfc:stone/knife/igneous_extrusive");
                    out.println("cut " + player.getInventory().getItem(1).saveOptional(level.registryAccess()));
                });
                test("cellar", this::placeWheel);
                test("timer", this::startSealedBarrel);
                test("kitchen", this::kitchen);
            }
            if (tick == 41) {
                inspect();
                out.println("fuel rest=" + pot.getInventory().insertItem(AbstractFirepitBlockEntity.SLOT_FUEL_INPUT, item("tfc:wood/log/oak"), false));
            }
            if (tick == 61) {
                out.println("fuel " + pot.getInventory().serializeNBT(level.registryAccess()));
                if (pot.getInventory().getStackInSlot(0).isEmpty()) {
                    out.println("fallback to use log");
                    use(pot.getBlockPos(), "tfc:wood/log/oak");
                }
                out.println("light=" + pot.light(pot.getBlockState()));
            }
            if (tick == 81 && !pot.getBlockState().getValue(FirepitBlock.LIT)) {
                out.println("ignition failed");
                tick = -1;
            }
            if (tick % 200 == 0) inspect();
            if (tick == 1001 || tick == 1002 || tick == 1020) test("timer", this::measureBarrel);
            if (pot != null && pot.getOutput() != null) {
                inspect();
                out.println("after " + pot.getInventory().serializeNBT(level.registryAccess()));
                for (int i = 0; i < 2; ++i) {
                    player.getInventory().clearContent(); // separate diner for each serving
                    use(pot.getBlockPos(), "tfc:ceramic/bowl");
                    for (var stack : player.getInventory().items) {
                        if (stack.is(item("tfc:food/vegetables_soup").getItem())) {
                            out.println("served " + stack.saveOptional(level.registryAccess()));
                            var result = stack.finishUsingItem(level, player);
                            out.println("finishUsingItem " + result + " inventory=" +
                                player.getInventory().items.stream().filter(s -> !s.isEmpty()).toList());
                            break;
                        }
                    }
                }
                inspect();
                tick = -1;
            } else if (tick >= 2600) {
                out.println("TIMEOUT");
                tick = -1;
            }
        } catch (Throwable t) {
            t.printStackTrace();
            if (out != null) t.printStackTrace(out);
            tick = -1;
        }
        if (tick == -1) {
            if (out != null) out.close();
            if (!empty) Calendars.SERVER.setPlayersLoggedOn(false);
            server.halt(false);
        }
    }
}
