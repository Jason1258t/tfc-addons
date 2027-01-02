package frontier.devtest;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import static frontier.devtest.IntegratedEconomyTest.*;
import static frontier.devtest.SupplyTest.require;

/** Real Numismatics block interactions and withdrawal slots, disposable accounts and server test actors. */
@EventBusSubscriber(modid="frontier_devtest")
public final class DepositorProbe18 {
    private static final String NS="dev.ithundxr.createnumismatics.content.";
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-deposit18").requires(s->s.hasPermission(4)).executes(c->{
            try {
                run(c.getSource().getLevel());
                String line="FRONTIER DEPOSIT18 PASS mass=66 wallet=2spur+2bevel+3sprocket bank=0+0 gross=18 net=16 foreign=blocked repeat=blocked";
                System.out.println(line);
                c.getSource().sendSuccess(()->Component.literal(line),false);
                return 1;
            } catch (Exception | AssertionError | LinkageError error) {
                error.printStackTrace();
                String line="ASSERTFAIL FRONTIER DEPOSIT18 "+error;
                System.out.println(line);
                c.getSource().sendFailure(Component.literal(line));
                return 0;
            }
        }));
    }

    private static ServerPlayer actor(ServerLevel level,int i,BlockPos pos) {
        var p=FakePlayerFactory.get(level,new GameProfile(new UUID(1204,i),"Depositor"+i));
        require(p.getInventory().isEmpty() && !p.isCreative(),"fresh survival fixture");
        p.setPos(Vec3.atBottomCenterOf(pos.north(2)));
        return p;
    }

    private static ItemStack card(ServerPlayer owner) throws Exception {
        var stack=SupplyTest.item("numismatics:white_card");
        Class.forName(NS+"bank.CardItem").getMethod("set",ItemStack.class,UUID.class).invoke(null,stack,owner.getUUID());
        return stack;
    }

    private static void place(ServerLevel level,BlockPos pos,ServerPlayer owner,boolean brass) throws Exception {
        var id=ResourceLocation.parse("numismatics:"+(brass?"brass":"andesite")+"_depositor");
        var block=BuiltInRegistries.BLOCK.getOptional(id).orElseThrow();
        var state=block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH);
        require(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos,state),"depositor site");
        block.setPlacedBy(level,pos,state,owner,new ItemStack(block));
        var be=level.getBlockEntity(pos);
        var type=be.getClass();
        var cards=(Container)type.getField("cardContainer").get(be);
        cards.setItem(0,card(owner));
        require(owner.getUUID().equals(type.getMethod("getDepositAccount").invoke(be)),"recipient card");
        if (brass) {
            var coin=Class.forName(NS+"backend.Coin");
            for (var denomination:coin.getEnumConstants()) {
                String name=((Enum<?>)denomination).name();
                int n=name.equals("SPROCKET") || name.equals("SPUR")?1:0;
                type.getMethod("setPrice",coin,int.class).invoke(be,denomination,n);
            }
            require(type.getMethod("getTotalPrice").invoke(be).equals(17),"brass price");
        }
    }

    private static void use(ServerLevel level,BlockPos pos,ServerPlayer actor,boolean powered) {
        var hit=new BlockHitResult(Vec3.atCenterOf(pos).add(0,0,-.5),Direction.NORTH,pos,false);
        actor.gameMode.useItemOn(actor,level,actor.getMainHandItem(),HAND,hit);
        require(level.getBlockState(pos).getValue(BlockStateProperties.POWERED)==powered,"redstone signal");
    }

    private static void verify(ServerPlayer a,ServerPlayer b,Object aa,Object bb,int x,int y,int pocket,String stage) throws Exception {
        require(balance(aa)==x && balance(bb)==y && cash(a)+cash(b)==pocket && mass(a,b,aa,bb)==66,
                stage+" bank="+balance(aa)+"+"+balance(bb)+" wallet="+cash(a)+"+"+cash(b));
        System.out.println("FRONTIER DEPOSIT18 "+stage+" bank="+x+"+"+y+" wallet="+pocket);
    }

    private static void run(ServerLevel level) throws Exception {
        var stone=level.getSharedSpawnPos().above(8);
        var brass=stone.east(2);
        var a=actor(level,1,stone);
        var b=actor(level,2,brass);
        var stranger=actor(level,3,brass);
        Object aa=account(a),bb=account(b);
        require(balance(aa)==0 && balance(bb)==0 && balance(account(stranger))==0,"dirty bank");
        place(level,stone,a,false);
        place(level,brass,b,true);
        a.setItemInHand(HAND,SupplyTest.item("numismatics:cog"));
        b.setItemInHand(HAND,SupplyTest.item("numismatics:spur").copyWithCount(2));
        verify(a,b,aa,bb,0,0,66,"initial");
        depositAll(a,aa);
        use(level,stone,b,true);
        verify(a,b,aa,bb,65,0,1,"cash");
        use(level,stone,b,true);
        verify(a,b,aa,bb,65,0,1,"cash-repeat");
        b.setItemInHand(InteractionHand.OFF_HAND,b.getMainHandItem());
        b.setItemInHand(HAND,card(b));
        use(level,brass,b,false);
        verify(a,b,aa,bb,65,0,1,"insufficient");
        stranger.setItemInHand(HAND,card(a));
        use(level,brass,stranger,false);
        require(cash(stranger)==0 && balance(account(stranger))==0,"foreign funds");
        verify(a,b,aa,bb,65,0,1,"foreign");
        var payer=stranger.getMainHandItem();
        stranger.setItemInHand(HAND,ItemStack.EMPTY);
        require(a.getMainHandItem().isEmpty(),"occupied hand");
        a.setItemInHand(HAND,payer);
        use(level,brass,a,true);
        verify(a,b,aa,bb,48,17,1,"card");
        use(level,brass,a,true);
        verify(a,b,aa,bb,48,17,1,"card-repeat");
        withdrawExact(a,aa,"sprocket",3);
        withdrawExact(b,bb,"bevel",2);
        withdrawExact(b,bb,"spur",1);
        verify(a,b,aa,bb,0,0,66,"withdrawn");
        require(count(a,"numismatics:sprocket")==3 && count(b,"numismatics:bevel")==2
                && count(b,"numismatics:spur")==2,"incorrect denominations");
    }
}
