package tfc.destroy.extras.devtest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlock;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** Контрольные предметы из реестра, отдельные от проверки происхождения полимеров. */
@EventBusSubscriber(modid = DestroyExtrasTest.MOD_ID)
public final class RubberPathTest {
    private static final String AFC = "afc:rubber_bar", SBR = "destroy:polystyrene_butadiene";
    private static final String PE = "destroy:polyethene", ISO = "destroy:polyisoprene";
    private static final String BELT = "create:belt_connector", HOSE = "create:hose_pulley";
    private static final String PRESS = "tfc_plans:create/belt_connector_pressing_rubber";
    private static final String WIRE = "electroenergetics:insulated_wire";
    private static final List<String> INPUTS = List.of(AFC, SBR, ISO);
    private final ServerLevel level;

    private RubberPathTest(ServerLevel level) { this.level = level; }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("industryrubber").requires(s -> s.hasPermission(2));
        for (String step : List.of("setup", "feed", "check"))
            root.then(Commands.literal(step).executes(c -> run(c.getSource(), step)));
        event.getDispatcher().register(root);
    }

    private static int run(CommandSourceStack source, String step) {
        try {
            var test = new RubberPathTest(source.getLevel());
            for (int i = 0; i < INPUTS.size(); i++) {
                String id = INPUTS.get(i);
                var pos = new BlockPos(18 + i * 5, -50, 8);
                String detail = switch (step) {
                    case "setup" -> { test.setup(pos); yield "base=" + pos; }
                    case "feed" -> test.feed(pos, id);
                    case "check" -> test.check(pos, id);
                    default -> throw new IllegalArgumentException(step);
                };
                source.sendSystemMessage(Component.literal("RUBBER " + step + " input=" + id + " " + detail));
            }
            if (step.equals("check")) {
                test.crafts();
                source.sendSystemMessage(Component.literal("RUBBER craft hose=8 manual=4 wire=6 heavy=3 early=4"));
            }
            source.sendSystemMessage(Component.literal("RUBBER " + step + " tick=" + test.level.getGameTime() + " passed=1"));
            return 1;
        } catch (Exception | LinkageError error) {
            source.sendSystemMessage(Component.literal("RUBBER ASSERTFAIL " + step + " " + error));
            error.printStackTrace();
            return 0;
        }
    }

    private static void require(boolean valid, String why) {
        if (!valid) throw new IllegalStateException(why);
    }

    private static ItemStack item(String id) {
        return id.isEmpty() ? ItemStack.EMPTY :
            new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow());
    }

    private void setup(BlockPos pos) {
        var head = pos.above(2);
        var motor = head.north();
        for (var p : List.of(pos, pos.above(), head, motor)) require(level.isEmptyBlock(p), "occupied " + p);
        level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(head, AllBlocks.MECHANICAL_PRESS.getDefaultState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        level.setBlockAndUpdate(motor, AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(CreativeMotorBlock.FACING, Direction.SOUTH));
        ((CreativeMotorBlockEntity) level.getBlockEntity(motor)).generatedSpeed.setValue(128);
    }

    private List<ItemEntity> drops(BlockPos pos) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(pos.above()).inflate(1.5));
    }

    private String feed(BlockPos pos, String id) {
        var press = (MechanicalPressBlockEntity) level.getBlockEntity(pos.above(2));
        require(Math.abs(press.getSpeed()) == 128 && drops(pos).isEmpty(), "press " + pos);
        var stack = item(id);
        var input = new SingleRecipeInput(stack);
        var matches = level.getRecipeManager().getRecipes().stream()
            .filter(r -> r.value() instanceof PressingRecipe recipe && recipe.matches(input, level))
            .map(r -> r.id().toString()).toList();
        var expected = id.equals(ISO) ? List.<String>of() : List.of(PRESS);
        require(matches.equals(expected), id + " matches=" + matches);
        require(press.getRecipe(stack).stream().map(r -> r.id().toString()).toList().equals(expected), "selection " + id);
        var drop = new ItemEntity(level, pos.getX() + .5, pos.getY() + 1.05, pos.getZ() + .5, stack);
        drop.setDeltaMovement(Vec3.ZERO);
        require(level.addFreshEntity(drop), id);
        return "rpm=" + press.getSpeed() + " matches=" + matches;
    }

    private String check(BlockPos pos, String id) {
        var found = drops(pos);
        require(found.size() == 1, id + " entities=" + found.size());
        var result = found.getFirst().getItem();
        require(result.is(item(id.equals(ISO) ? ISO : BELT).getItem()) && result.getCount() == 1, id + " -> " + result);
        return "result=" + BuiltInRegistries.ITEM.getKey(result.getItem()) + " count=" + result.getCount();
    }

    private void craft(String recipe, String out, int count, String... ids) {
        var stacks = new ArrayList<ItemStack>();
        for (var id : ids) stacks.add(item(id));
        var input = CraftingInput.of(3, ids.length / 3, stacks);
        var all = level.getRecipeManager().getRecipesFor(RecipeType.CRAFTING, input, level);
        var matches = all.stream().map(h -> h.id().toString()).toList();
        require(matches.equals(List.of(recipe)), stacks + " matches=" + matches);
        var result = all.getFirst().value().assemble(input, level.registryAccess());
        require(result.is(item(out).getItem()) && result.getCount() == count, recipe + " -> " + result);
    }

    private void crafts() {
        for (var id : List.of("afc:pot/rubber_temp", "afc:pot/rubber", "create:mixing/rubber_bar",
                "create:compacting/latex"))
            require(level.getRecipeManager().byKey(ResourceLocation.parse(id)).isPresent(), id);
        for (int mask = 0; mask < 8; mask++) {
            var a = (mask & 1) == 0 ? AFC : SBR;
            var b = (mask & 2) == 0 ? AFC : SBR;
            var c = (mask & 4) == 0 ? AFC : SBR;
            craft("tfc_plans:create/hose_pulley_rubber", HOSE, 1, "", "create:copper_casing", "",
                a, b, c, "", "create:copper_sheet", "");
        }
        for (var s : List.of(AFC, SBR))
            craft("create:crafting/kinetics/belt_connector", BELT, 1, s, s, s, s, s, s);
        for (var s : List.of(ISO, SBR))
            craft("destroy:crafting/belt_connector_from_rubber", BELT, 4, s, s, s);
        for (var s : List.of(AFC, SBR, PE)) {
            for (var w : List.of("electroenergetics:copper_wire", "immersiveengineering:wire_copper"))
                craft("electroenergetics:crafting/insulated_wire", WIRE, 8, w, w, w, w, s, w, w, w, w);
            String p = "minecraft:paper";
            craft("electroenergetics:crafting/heavily_insulated_wire", "electroenergetics:heavily_insulated_wire",
                4, p, WIRE, p, WIRE, s, WIRE, p, WIRE, p);
        }
    }
}
