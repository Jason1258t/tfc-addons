package frontier.devtest;

import frontier.Earthworks;
import frontier.FieldWork;
import frontier.LandCommand;
import frontier.PrivateEmployment;
import frontier.SettlementService;
import frontier.Territory;
import java.util.List;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.devtest.SupplyTest.*;

/** The only crop source is the strip from F6. Exercise the same parcel before and after a process restart. */
@EventBusSubscriber(modid="frontier_devtest")
public final class WaveEightTest {
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-w8-test").requires(src->src.hasPermission(2));
        for (String action:List.of("stop","restart","move")) test.then(Commands.literal(action).executes(c->{
            try {
                String report=action.equals("move") ? move() : checkLand(action);
                c.getSource().sendSuccess(()->Component.literal(report),false);
                return 1;
            } catch (Throwable ex) {
                ex.printStackTrace();
                c.getSource().sendFailure(Component.literal("ASSERTFAIL Wave 8 "+ex));
                return 0;
            }
        }));
        event.getDispatcher().register(test);
    }

    private static void denied(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException|IllegalStateException expected) { return; }
        throw new AssertionError("action was not rejected");
    }
    private static int previousSlot=-1;

    // Let the cancelled hand interaction finish before issuing another placement.
    private static String move() {
        var c=context();
        var land=Territory.get(level);
        var free=BASE.offset(16,0,4);
        require(previousSlot>=0 && owner.getInventory().selected==7 && owner.getMainHandItem().is(Items.CHEST)
                && owner.getMainHandItem().getCount()==1 && land.at(free)==null,"no retained chest or occupied");
        near(free);
        PrivateEmployment.placeChest(c,free);
        require(owner.getMainHandItem().isEmpty() && chest(free)!=null
                && land.at(free).kind()==Territory.Kind.STORAGE,"move failed");
        owner.getInventory().selected=previousSlot;
        previousSlot=-1;
        near(FARM);
        return "FRONTIER W8 MOVE PASS relocated=true at="+free.toShortString()+" spent=1";
    }

    private static String checkLand(String action) {
        var c=context();
        var land=Territory.get(level);
        var plan=FieldWork.planView(level,farmer);
        var soil=F5Test.FIRST.west();
        var field=land.at(soil);
        require(plan.done() && plan.completed()==12 && plan.order().equals(F5Test.ORDER) && field!=null
                && field.kind()==Territory.Kind.FIELD && field.operator().equals(farmer)
                && field.cells().size()==36 && plan.plots().stream().allMatch(v->field.equals(land.at(v.soil()))
                && level.isEmptyBlock(v.soil().above())),"strip or parcel mismatch");
        if (action.equals("stop")) {
            denied(()->LandCommand.demolish(owner,CORE,field.id()));
            Earthworks.status(owner,CORE,farmer,true);
        }
        denied(()->Earthworks.status(owner,CORE,farmer,false));
        int selected=owner.getInventory().selected;
        owner.getInventory().selected=7;
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        var target=soil.above();
        near(target);
        denied(()->PrivateEmployment.placeChest(c,target));
        // Exercise actual item placement without going through the Frontier chest command.
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(target),Direction.UP,soil,false);
        owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,hit);
        denied(()->land.reserve(c.town().id(),OWNER,Territory.Kind.STORAGE,List.of(soil.below(),target)));
        require(owner.getMainHandItem().getCount()==1 && level.isEmptyBlock(target)
                && field.equals(land.at(soil)) && SettlementService.balance(c)==0,"changed field or paid on denial");
        if (action.equals("restart")) previousSlot=selected;
        else {
            owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            owner.getInventory().selected=selected;
        }
        near(FARM);
        return "FRONTIER W8 LAND "+action+" PASS parcel="+field.id()+" farmer="+farmer
                +" beds=12 stopped=true blocked=true lost=0 hand=blocked";
    }
}
