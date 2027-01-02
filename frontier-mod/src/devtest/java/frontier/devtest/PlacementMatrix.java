package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static frontier.devtest.SupplyTest.*;

/** Disposable copy of the successful F6 harvest. Vary only the delay and the candidate site. */
@EventBusSubscriber(modid="frontier_devtest")
public final class PlacementMatrix {
    private static final BlockPos FIELD=BASE.offset(27,0,4);
    private static final BlockPos[] SITES={BASE.offset(28,0,13),BASE.offset(16,0,4)};
    private static final int[] GAPS={0,0,40,40,1,1,0,0};
    private static int clock=-1,trial,placeAt=-1,waitUntil=90,denied;
    private static String outcome="idle", observations="";
    private static boolean testing;
    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("frontier-matrix").requires(s->s.hasPermission(2))
                .then(Commands.literal("start").executes(c->{
                    if (clock!=-1) return 0;
                    clock=0; outcome="running";
                    c.getSource().sendSuccess(()->Component.literal("MATRIX START"),false);return 1;
                })).then(Commands.literal("report").executes(c->{
                    c.getSource().sendSuccess(()->Component.literal(outcome+observations),false);return 1;
                })));
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void click(PlayerInteractEvent.RightClickBlock e) {
        if (testing && e.getEntity()==owner) log("rightClick "+e.getPos()+" cancelled="+e.isCanceled()+" item="+e.getUseItem());
    }
    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void place(BlockEvent.EntityPlaceEvent e) {
        if (testing && e.getEntity()==owner) log("placed "+e.getPos()+" cancelled="+e.isCanceled());
    }
    private static void log(String s){System.out.println("FRONTIER MATRIX "+trial+" tick="+clock+" "+s);}
    private static void field() {
        owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
        near(FIELD);
        var parcel=Territory.get(level).at(FIELD);
        require(parcel!=null && parcel.kind()==Territory.Kind.FIELD,"missing field");
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(FIELD),Direction.UP,FIELD.below(),false);
        var result=owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,hit);
        require(owner.getMainHandItem().getCount()==1 && level.isEmptyBlock(FIELD)
                && parcel.equals(Territory.get(level).at(FIELD)),"hand bypass");
        log("field="+result);
        denied++;
    }
    private static void move() {
        var site=SITES[trial%2];
        near(site);
        require(level.isEmptyBlock(site),"occupied");
        log("floor="+level.getBlockState(site.below())+" nearby="+level.getEntities(owner,
                new net.minecraft.world.phys.AABB(site)).stream().map(e->e.getType().toString()).toList());
        boolean ok=false;
        try {
            PrivateEmployment.placeChest(context(),site);
            require(level.getBlockState(site).is(Blocks.CHEST) && owner.getMainHandItem().isEmpty(),"debit");
            ok=true;
        } catch (IllegalArgumentException ex) {
            log("denied "+ex.getMessage());
            require(owner.getMainHandItem().getCount()==1 && level.isEmptyBlock(site),"loss");
        }
        observations+=" "+(trial%2==0?"A":"B")+(trial>=6?"control":GAPS[trial])+"="+(ok?"ok":"denied");
        if (ok) level.removeBlock(site,false);
        trial++;
        placeAt=-1;
        waitUntil=clock+12;
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (!outcome.equals("running")) return;
        try {
            level=e.getServer().overworld();
            if (++clock==1) for (int x=100;x<=101;x++) level.setChunkForced(x,100,true);
            if (clock<waitUntil) return;
            if (clock==90) {
                owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
                near(FARM);
                level.players().add(owner);
                owner.getInventory().selected=7;
            }
            testing=true;
            if (placeAt<0) {
                if (trial<6) field();
                else owner.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.CHEST));
                placeAt=clock+GAPS[trial];
            }
            if (clock==placeAt) move();
            if (trial<GAPS.length) return;
            require(denied==6,"field trials");
            outcome="FRONTIER MATRIX MEASURED fieldBlocked="+denied;
        } catch(Throwable ex) {
            outcome="ASSERTFAIL MATRIX "+ex;ex.printStackTrace();
        } finally { testing=false; }
        log(outcome+observations);
        if (owner!=null) level.players().remove(owner);
        for (int x=100;x<=101;x++) level.setChunkForced(x,100,false);
    }
}
