package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.LandCommand;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.SupplyTest.*;
import static net.minecraft.world.InteractionHand.*;

/** Real item uses on the server. FieldHandsScene covers client prediction separately. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT9 {
    private static final BlockPos SITE=SOIL.above(), FREE=SITE.east(5), FARMING=SITE.east(3);
    private static int clock,blocked;
    private static boolean running,multi;
    private static String outcome="T9 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-t9-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (clock!=0 || running || !frontier.SettlementRoster.get(c.getSource().getServer().overworld()).towns().isEmpty())
                return 0;
            outcome="T9 START";
            running=true;
            c.getSource().sendSuccess(()->Component.literal(outcome),false);
            return 1;
        }));
        cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(outcome+" ticks="+clock),false);
            return outcome.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(cmd);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void observe(BlockEvent.EntityPlaceEvent event) {
        if (!running || event.getEntity()!=owner || !event.isCanceled()) return;
        blocked++;
        if (event instanceof BlockEvent.EntityMultiPlaceEvent e
                && e.getReplacedBlockSnapshots().stream().anyMatch(s->s.getPos().equals(SITE.south()))
                && e.getReplacedBlockSnapshots().stream().anyMatch(s->s.getPos().equals(SITE))) multi=true;
    }

    private static void use(BlockPos pos,InteractionHand hand,ItemStack held) {
        near(pos);
        owner.setYRot(180);
        require(owner.getDirection()==Direction.NORTH && !owner.isCreative(),"survival orientation");
        var other=hand==MAIN_HAND ? OFF_HAND : MAIN_HAND;
        owner.setItemInHand(other,new ItemStack(Items.STICK,3));
        owner.setItemInHand(hand,held);
        var surface=block(pos.below()).startsWith("tfc:farmland/")
                ? Vec3.atCenterOf(pos.below()).add(0,.4375,0) : Vec3.atBottomCenterOf(pos);
        var hit=new BlockHitResult(surface,Direction.UP,pos.below(),false);
        var result=owner.gameMode.useItemOn(owner,level,owner.getItemInHand(hand),hand,hit);
        trace("T9 use "+hand+" "+pos.toShortString()+" result="+result+" cancelled="+blocked);
        require(owner.getItemInHand(other).is(Items.STICK) && owner.getItemInHand(other).getCount()==3,
                "changed other hand");
    }

    private static void denied(BlockPos pos,InteractionHand hand,Item item) {
        int prior=blocked;
        var land=Territory.get(level);
        var field=land.at(SITE);
        var target=land.at(pos);
        var before=new ItemStack(item);
        use(pos,hand,before.copy());
        require(blocked==prior+1 && ItemStack.matches(before,owner.getItemInHand(hand))
                && level.isEmptyBlock(pos) && level.isEmptyBlock(SITE) && field.equals(land.at(SITE))
                && java.util.Objects.equals(target,land.at(pos))
                && level.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(2),drop->drop.getItem().is(item)).isEmpty(),
                "placement bypass, loss or drop "+item);
    }

    private static void control(BlockPos pos,InteractionHand hand,Item item) {
        use(pos,hand,owner.getItemInHand(hand));
        require(owner.getItemInHand(hand).isEmpty() && level.getBlockState(pos).getBlock().asItem()==item,
                "control failed "+item);
    }

    private static void farm(UUID town) {
        var land=Territory.get(level);
        var ground=FARMING.below();
        level.setBlock(FARMING.below(3),Blocks.STONE.defaultBlockState(),2);
        level.setBlock(FARMING.below(2),Blocks.AIR.defaultBlockState(),2);
        level.setBlock(ground,Blocks.AIR.defaultBlockState(),2);
        var id=land.field(town,OWNER,OWNER,List.of(ground),null,true);
        denied(FARMING.below(2),OFF_HAND,Items.HOPPER);
        use(FARMING.below(2),MAIN_HAND,new ItemStack(Items.STONE));
        require(level.getBlockState(FARMING.below(2)).is(Blocks.STONE),"foundation repair");
        use(ground,MAIN_HAND,item("tfc:dirt/mollisol"));
        require(block(ground).equals("tfc:dirt/mollisol"),"soil repair");
        level.setBlock(ground.south(2),Blocks.WATER.defaultBlockState(),2);
        use(FARMING,MAIN_HAND,item("tfc:metal/hoe/copper"));
        require(block(ground).equals("tfc:farmland/mollisol"),"hoe blocked");
        use(FARMING,OFF_HAND,item(SEED));
        require(block(FARMING).equals("tfc:crop/cabbage") && owner.getOffhandItem().isEmpty()
                && land.at(FARMING).id().equals(id),"TFC planting blocked");
    }

    private static String block(BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
    }

    private static void run() {
        StandCalendar.set(level,1200);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        near(FARM);
        level.players().add(owner);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-2,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        var town=context().town().id();
        var land=Territory.get(level);
        land.found(town,BASE,BASE.offset(31,0,15));
        level.setBlock(SOIL,Blocks.DIRT.defaultBlockState(),3);
        var parcel=land.field(town,OWNER,OWNER,List.of(SOIL),null,true);
        denied(SITE,MAIN_HAND,Items.CHEST);
        control(FREE,MAIN_HAND,Items.CHEST);
        denied(SITE,OFF_HAND,Items.SHULKER_BOX);
        control(FREE.east(),OFF_HAND,Items.SHULKER_BOX);
        denied(SITE,MAIN_HAND,Items.HOPPER);
        control(FREE.east(2),MAIN_HAND,Items.HOPPER);
        denied(SITE,OFF_HAND,Items.STONE_BRICKS);
        control(FREE.east(3),OFF_HAND,Items.STONE_BRICKS);
        denied(SITE.south(),MAIN_HAND,Items.RED_BED);
        require(multi,"no multi-place across field edge");
        control(FREE.east(4).south(),MAIN_HAND,Items.RED_BED);
        require(level.getBlockState(FREE.east(4)).is(Blocks.RED_BED),"missing bed head");
        farm(town);
        var decree=LandCommand.demolish(owner,CORE,parcel);
        denied(SITE,OFF_HAND,Items.SHULKER_BOX);
        require(land.at(SITE).state()==Territory.State.CLEARING,"decree released field");
        LandCommand.finish(owner,CORE,decree);
        control(SITE,OFF_HAND,Items.SHULKER_BOX);
        require(land.at(SITE)==null && block(FARMING).equals("tfc:crop/cabbage"),"release crossed fields");
        outcome="FRONTIER T9 PASS blocked="+blocked+" multi=both hands=both support=stone hoe=ok crop=cabbage released=1";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!running) return;
        level=event.getServer().overworld();
        try {
            if (++clock==1) force(true);
            if (clock<90) return;
            run();
        } catch (Throwable failure) {
            outcome="ASSERTFAIL T9 "+failure;
            failure.printStackTrace();
        }
        running=false;
        trace(outcome);
        if (owner!=null) level.players().remove(owner);
        force(false);
    }

    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }
}
