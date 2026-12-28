package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.SettlementService;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable world. The UI forecast must equal the existing command and leave all stock untouched. */
@EventBusSubscriber(modid="frontier_devtest")
public final class FieldT17 {
    private static final BlockPos OUT=SOIL.south(4),OTHER=SOIL.east(3),MISSING=SOIL.east(6);
    private static String outcome;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-t17-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (outcome!=null || ticks!=0) return 0;
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T17 START"),false);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal("FRONTIER T17 "+outcome+" ticks="+ticks),false);
            return 1;
        })));
    }

    private static CompoundTag page(BlockPos pos,Territory.Parcel field,int crop,boolean ok) throws Exception {
        var method=Class.forName("frontier.LandLedger").getDeclaredMethod("page",
                ServerPlayer.class,BlockPos.class,LandBook.Request.class);
        method.setAccessible(true);
        var q=new LandBook.Request(owner.containerMenu.containerId,field==null?INSPECT:FIELD_FORECAST,SOIL,pos,pos,
                field==null?LandBook.NONE:field.id(),field==null?0:field.version(),crop);
        var out=(CompoundTag)method.invoke(null,owner,CORE,q);
        require(out.getBoolean("Success")==ok && out.contains("Error")!=ok && (ok || !out.contains("Forecast")),
                "unexpected "+q.action()+" "+out.getString("Error"));
        return out;
    }

    private static CompoundTag inspect(BlockPos pos) throws Exception {
        var result=page(pos,null,0,true);
        var care=result.getCompound("FieldCare");
        require(result.getBoolean("Field") && care.getLong("Pos")==pos.asLong()
                && result.getUUID("Parcel").equals(Territory.get(level).at(pos).id()),"field selection "+pos);
        return care;
    }

    private static void run() throws Exception {
        var land=Territory.get(level);
        var town=context().town().id();
        owner.containerMenu=new FactoriaCoreMenu(51,owner.getInventory(),CORE);
        require(owner.containerMenu.stillValid(owner),"book range");
        plot(SOIL);
        level.setBlock(OUT.below(),Blocks.STONE.defaultBlockState(),2);
        level.setBlock(OUT,Blocks.AIR.defaultBlockState(),3);
        Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,null,true);
        var field=land.at(SOIL);
        require(inspect(SOIL).getString("Reason").contains("точка подачи"),"no outlet");
        page(SOIL,field,0,false);
        Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,OUT,true);
        land.field(town,OWNER,farmer,List.of(OTHER),null,true);
        land.field(town,OWNER,new UUID(17,1),List.of(MISSING),null,true);
        chest(FARM).setItem(2,item("tfc:rock/aqueduct/andesite"));
        chest(CITY).setItem(1,item(SPUR).copyWithCount(7));
        var lookup=level.registryAccess();
        var before=land.save(new CompoundTag(),lookup);
        var stores=chest(FARM).saveWithoutMetadata(lookup);
        var soil=level.getBlockState(SOIL);
        var water=level.getFluidState(OUT);
        var care=Earthworks.status(owner,CORE,farmer,false);
        require(inspect(OTHER).getString("Reason").contains("другому полю"),"wrong field");
        require(inspect(MISSING).getString("Reason").contains("фермера"),"missing farmer");
        page(OTHER,land.at(OTHER),0,false);
        page(OTHER,field,0,false);
        page(SOIL,field,2,false);
        var cropType=Class.forName("frontier.FieldCrop");
        var direct=Earthworks.class.getDeclaredMethod("forecast",ServerPlayer.class,BlockPos.class,UUID.class,cropType);
        direct.setAccessible(true);
        for (int i=0;i<2;i++) {
            var pos=i==0?SOIL.above():SOIL.below();
            var card=inspect(pos);
            require(card.getInt("Beds")==1 && card.getLong("Outlet")==OUT.asLong()
                    && card.getString("Reason").isEmpty(),"wrong summary "+card);
            var expected=direct.invoke(null,owner,CORE,farmer,cropType.getEnumConstants()[i]);
            var actual=page(pos,field,i,true);
            require(expected.equals(actual.getString("Forecast")) && actual.getInt("Choice")==i
                    && actual.getLong("Version")==field.version() && actual.getUUID("Parcel").equals(field.id())
                    && actual.getLong("Pos")==pos.asLong(),"book differs from Earthworks "+actual);
            System.out.println("FRONTIER T17 "+expected);
        }
        require(before.equals(land.save(new CompoundTag(),lookup)) && care.equals(Earthworks.status(owner,CORE,farmer,false))
                && stores.equals(chest(FARM).saveWithoutMetadata(lookup)) && SettlementService.balance(context())==7
                && level.getBlockState(SOIL)==soil && level.getFluidState(OUT)==water && level.isEmptyBlock(OUT),
                "forecast changed world, job, land or stock");
        Earthworks.status(owner,CORE,farmer,true);
        require(inspect(SOIL).getString("Reason").contains("нет поручения"),"care not stopped");
        page(SOIL,field,1,false);
        require(land.at(SOIL).id().equals(field.id()),"maintenance released land");
        outcome="PASS crops=2 wrongField=blocked noOutlet=blocked noFarmer=blocked stopped=blocked stock=unchanged";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(outcome)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            if (ticks==90) start();
            require(ticks<1800,"immigration timeout");
            if (context().town().independent(farmer)==null) return;
            run();
        } catch (Throwable ex) {
            outcome="ASSERTFAIL T17 "+ex;
            ex.printStackTrace();
        }
        System.out.println("FRONTIER T17 "+outcome);
        if (owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        force(false);
    }
    private static void force(boolean active) {
        for (int x=100;x<=101;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,active);
    }
}
