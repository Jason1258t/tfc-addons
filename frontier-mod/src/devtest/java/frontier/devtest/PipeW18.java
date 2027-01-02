package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.Frontier;
import frontier.Territory;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static frontier.devtest.IrrigationW17.*;
import static frontier.devtest.SupplyTest.*;

/** The grid is a fixture, the selected recipes, placement, owner clicks and tank are real. */
final class PipeW18 {
    private static final BlockPos VALVE=OUT.north(2), SECOND=SOIL.west(2);
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static final String BOARD="tfc:wood/planks/oak", SHEET="tfc:metal/sheet/copper";

    private static ItemStack assemble(String name,String... ingredients) {
        var grid=CraftingInput.of(3,ingredients.length/3,Arrays.stream(ingredients)
                .map(i->i.isEmpty()?ItemStack.EMPTY:item(i)).toList());
        var hit=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
        require(hit.id().toString().equals("frontier:"+name),"effective recipe "+hit.id());
        return hit.value().assemble(grid,level.registryAccess());
    }

    private static void place(BlockPos against) {
        owner.setPos(Vec3.atBottomCenterOf(against.west(2).above()));
        var hit=new BlockHitResult(Vec3.atCenterOf(against).add(0,0,-0.5),Direction.NORTH,against,false);
        require(owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),HAND,hit).consumesAction(),
                "placement against "+against);
    }

    static void prepareLine() throws Exception {
        for (var p:List.of(SOIL,SECOND,CONTROL)) plot(p);
        for (var p:List.of(SOIL,SECOND,CONTROL)) {
            level.setBlock(p.below(2),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(p.below(),Blocks.GRAVEL.defaultBlockState(),2);
        }
        for (var p:BlockPos.betweenClosed(VALVE,TANK)) {
            level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(p,Blocks.AIR.defaultBlockState(),3);
        }
        level.setBlock(TANK,net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getOptional(net.minecraft.resources.ResourceLocation.parse("create:fluid_tank"))
                .orElseThrow().defaultBlockState(),3);
        dry=hydration(SOIL,now());
        wet=dry+20;
        ready=ticks+40;
    }

    private static void click(ItemStack stack) {
        owner.setItemInHand(HAND,stack);
        owner.setPos(Vec3.atBottomCenterOf(VALVE.west().above()));
        var hit=new BlockHitResult(Vec3.atCenterOf(VALVE),Direction.UP,VALVE,false);
        require(owner.gameMode.useItemOn(owner,level,stack,HAND,hit).consumesAction(),"valve click");
    }

    static String run(int elapsed,NetworkBookF16 book) throws Exception {
        if (elapsed==0) {
            var pipes=assemble("irrigation_pipe",BOARD,SHEET,BOARD);
            require(pipes.is(Frontier.PIPE_ITEM.get()) && pipes.getCount()==4,"pipe output");
            var valve=assemble("irrigation_valve","","tfc:metal/rod/wrought_iron","",SHEET,SHEET,SHEET,
                    BOARD,"frontier:factoria_frame",BOARD);
            require(valve.is(Frontier.VALVE_ITEM.get()) && valve.getCount()==1,"valve output");
            owner.setShiftKeyDown(true);
            owner.setItemInHand(HAND,pipes);
            place(TANK);
            place(OUT);
            require(owner.getMainHandItem().getCount()==2,"placement cost");
            owner.setItemInHand(HAND,valve);
            place(OUT.north());
            owner.setShiftKeyDown(false);
            require(owner.getMainHandItem().isEmpty() && level.getBlockState(VALVE)
                    .getValue(BlockStateProperties.HORIZONTAL_FACING)==Direction.NORTH,"orientation");
            near(FARM);
            owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
            book.scan();
            book.connect(TANK);
            book.designate(TANK,TANK);
            require(tank().fill(new FluidStack(Fluids.WATER,1000),EXECUTE)==1000,"fill");
            Earthworks.plan(owner,CORE,farmer,List.of(SOIL,SECOND),wet,wet,VALVE,true);
            require(Territory.get(level).at(SOIL.west())==null && Territory.get(level).at(CONTROL)==null,
                    "path or control claimed");
            click(item("tfc:seeds/carrot"));
            click(ItemStack.EMPTY);
            require(level.getBlockEntity(VALVE).saveWithoutMetadata(level.registryAccess()).contains("IrrigationOrder"),
                    "no order");
            level.setBlock(OUT,level.getBlockState(OUT).cycle(BlockStateProperties.HORIZONTAL_AXIS),3);
            near(FARM);
        }
        if (elapsed==45) {
            require(remaining()==1000 && book.fieldStatus(SOIL).contains("Разверните трубу"),"rotated pipe");
            level.setBlock(OUT,Blocks.AIR.defaultBlockState(),3);
        }
        if (elapsed==90) {
            require(remaining()==1000 && hydration(SOIL,now())==dry,"missing section");
            level.setBlock(OUT,Frontier.IRRIGATION_PIPE.get().defaultBlockState(),3);
        }
        if (elapsed<150) return null;
        require(remaining()==950 && hydration(SOIL,now())==wet && hydration(SECOND,now())==wet
                && hydration(CONTROL,now())==dry && book.fieldStatus(SOIL).contains("50 мБ"),"sparse balance");
        return "PASS pipe recipes=2 placed=2 rotated=blocked gap=blocked beds=2 path=free control=dry water=1000-950";
    }
}
