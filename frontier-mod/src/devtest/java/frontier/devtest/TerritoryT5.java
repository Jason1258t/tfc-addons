package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreBlockEntity;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.LandSurvey;
import frontier.MarketZone;
import frontier.SettlementRoster;
import frontier.SettlementService;
import frontier.Territory;
import frontier.YardInspection;
import frontier.YardLand;
import frontier.materials.BlockPalette;
import frontier.materials.Materials;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolated D2/T5 fixture. Only the unrelated social and economic readiness result is supplied here. */
@EventBusSubscriber(modid="frontier_devtest")
public final class TerritoryT5 {
    private static final UUID OWNER=new UUID(11,5),GUEST=new UUID(11,6);
    private static final BlockPos ORIGIN=new BlockPos(1840,200,1840),BOOK=ORIGIN.offset(2,1,-1);
    private static final int FLAGS=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static int ticks;
    private static String phase,result="T5 not started";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var test=Commands.literal("frontier-t5-test").requires(src->src.hasPermission(2));
        for (String action:List.of("seed","resume")) test.then(Commands.literal(action).executes(c->{
            if (phase!=null) return 0;
            phase=action;
            result="T5 START "+action;
            c.getSource().sendSuccess(()->Component.literal(result),false);
            return 1;
        }));
        test.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(result+" ticks="+ticks),false);
            return result.contains("PASS")?1:0;
        }));
        event.getDispatcher().register(test);
    }

    private static void require(boolean good,String message) {
        if (!good) throw new AssertionError(message);
    }

    // No economy in this fixture. GrowthD4 exercises the real YARD and UPGRADE path.
    private static UUID ticket(ServerPlayer actor) throws ReflectiveOperationException {
        var method=YardLand.class.getDeclaredMethod("offer",ServerPlayer.class,BlockPos.class,
                YardLand.Report.class,YardInspection.Report.class,CompoundTag.class);
        method.setAccessible(true);
        var out=new CompoundTag();
        method.invoke(null,actor,BOOK,YardLand.preview(actor,BOOK),YardInspection.inspect(actor,BOOK),out);
        var layout=((FactoriaCoreBlockEntity)actor.serverLevel().getBlockEntity(BOOK)).postLayout();
        var positions=out.getLongArray("Gallery");
        require(positions.length==8 && positions[0]==layout.at(6,1,10).asLong()
                && positions[1]==layout.at(10,1,10).asLong(),"intake and shipping");
        for (int i=0;i<6;i++) require(positions[i+2]==layout.at(2*i+1,1,13).asLong(),"bin "+i);
        require(YardLand.registered(actor.serverLevel(),BOOK)==null && out.hasUUID("GalleryToken"),"preview mutated title");
        return out.getUUID("GalleryToken");
    }

    private static UUID fixtureApproval(ServerPlayer actor,UUID token,boolean ready) {
        try {
            var method=YardLand.class.getDeclaredMethod("approve",ServerPlayer.class,BlockPos.class,UUID.class,BooleanSupplier.class);
            method.setAccessible(true);
            return (UUID)method.invoke(null,actor,BOOK,token,(BooleanSupplier)()->ready);
        } catch (InvocationTargetException wrapped) {
            if (wrapped.getCause() instanceof RuntimeException reject) throw reject;
            throw new AssertionError(wrapped.getCause());
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static void deny(String label,Runnable operation) {
        try {
            operation.run();
            throw new AssertionError("unexpected approval "+label);
        } catch (IllegalArgumentException | IllegalStateException expected) {
            System.out.println("T5 rejected "+label+" "+expected.getMessage());
        }
    }

    private static ServerPlayer owner(ServerLevel level) {
        var actor=FakePlayerFactory.get(level,new GameProfile(OWNER,"YardLandOwner"));
        actor.setPos(Vec3.atBottomCenterOf(ORIGIN.east(2)));
        return actor;
    }

    private static void install(ServerLevel l,List<Materials.Cell> cells,Map<BlockPos,BlockState> prior)
            throws ReflectiveOperationException {
        var method=YardD2.class.getDeclaredMethod("install",ServerLevel.class,BlockPos.class,List.class,Map.class,Map.class);
        method.setAccessible(true);
        method.invoke(null,l,ORIGIN,cells,Map.of(),prior);
    }

    private static void seed(ServerLevel l) throws Exception {
        require(SettlementRoster.get(l).towns().isEmpty(),"T5 requires a fresh world");
        var actor=owner(l);
        var other=FakePlayerFactory.get(l,new GameProfile(GUEST,"YardLandGuest"));
        other.setPos(actor.position());
        for (var p:BlockPos.betweenClosed(ORIGIN.offset(0,-1,-14),ORIGIN.offset(14,-1,0)))
            l.setBlock(p,Blocks.STONE.defaultBlockState(),FLAGS);
        var matrix=BlockPalette.load(l);
        var shop=D0Project.cells(matrix,"I",0);
        install(l,shop,Map.of());
        var core=(FactoriaCoreBlockEntity)l.getBlockEntity(BOOK);
        core.setOwnerOnPlacement(actor);
        require(core.refresh() && core.isActivePost(),"bad shop");
        var layout=core.postLayout();
        var kept=new HashMap<BlockPos,BlockState>();
        for (var cell:shop) {
            var p=BlockPalette.at(ORIGIN,cell.pos());
            kept.put(p,l.getBlockState(p));
        }
        var stock=(ChestBlockEntity)l.getBlockEntity(layout.stock());
        stock.setItem(0,new ItemStack(Items.STICK,3));
        install(l,D0Project.cells(matrix,"II",0),kept);
        var market=MarketZone.fromCorners(ORIGIN.south(),ORIGIN.south(4).east(3),BOOK);
        for (var p:BlockPos.betweenClosed(ORIGIN.south(),ORIGIN.south(4).east(3)))
            l.setBlock(p,Blocks.STONE.defaultBlockState(),FLAGS);
        core.setMarketZone(market);
        var context=SettlementService.context(actor,BOOK,true);
        LandSurvey.scan(context,ORIGIN.offset(-2,-2,-17),ORIGIN.offset(17,11,6),true);
        var land=Territory.get(l);
        var survey=LandSurvey.get(l);
        var intake=layout.at(6,1,10);
        var chest=(ChestBlockEntity)l.getBlockEntity(intake);
        var old=survey.at(intake);
        var original=survey.at(layout.stock());
        require(old!=null && original!=null && YardInspection.inspect(actor,BOOK).valid(),"prebuilt survey");
        var initial=YardLand.preview(actor,BOOK);
        require(initial.clear() && initial.cells()==1521 && initial.parcel()==null,initial.summary());
        deny("missing consent",()->fixtureApproval(actor,LandBook.NONE,true));
        actor.containerMenu=new FactoriaCoreMenu(12,actor.getInventory(),BOOK);
        var earlier=ticket(actor);
        actor.containerMenu=new FactoriaCoreMenu(12,actor.getInventory(),BOOK);
        deny("reopened book with same menu ID",()->fixtureApproval(actor,earlier,true));
        var unready=ticket(actor);
        deny("readiness fixture false",()->fixtureApproval(actor,unready,false));
        deny("retry without review",()->fixtureApproval(actor,unready,true));
        var oldToken=ticket(actor);
        var renewed=ticket(actor);
        require(!renewed.equals(oldToken),"reused token");
        deny("superseded review",()->fixtureApproval(actor,oldToken,true));
        var foreign=ticket(actor);
        deny("foreign owner",()->fixtureApproval(other,foreign,true));

        var beforeStock=ticket(actor);
        chest.setItem(0,new ItemStack(Items.STICK,7));
        deny("stock before transfer",()->fixtureApproval(actor,beforeStock,true));
        require(chest.countItem(Items.STICK)==7,"content changed");
        chest.setItem(0,ItemStack.EMPTY);
        deny("reuse after emptying",()->fixtureApproval(actor,beforeStock,true));
        var beforeTitle=ticket(actor);
        var title=new CompoundTag();
        title.putUUID("Owner",GUEST);
        chest.getPersistentData().put("FrontierPrivate",title);
        deny("private",()->fixtureApproval(actor,beforeTitle,true));
        require(chest.getPersistentData().getCompound("FrontierPrivate").equals(title),"lost private data");
        chest.getPersistentData().remove("FrontierPrivate");

        var beforeSwap=ticket(actor);
        var bin=layout.at(11,1,13);
        var prior=l.getBlockEntity(bin);
        var same=l.getBlockState(bin);
        l.setBlock(bin,Blocks.AIR.defaultBlockState(),FLAGS);
        l.setBlock(bin,same,FLAGS);
        require(l.getBlockEntity(bin)!=prior && YardInspection.inspect(actor,BOOK).valid(),"identical replacement");
        deny("identical empty replacement",()->fixtureApproval(actor,beforeSwap,true));
        var beforeExtra=ticket(actor);
        var extra=layout.at(3,1,8);
        l.setBlock(extra,Blocks.BARREL.defaultBlockState(),FLAGS);
        deny("extra container",()->fixtureApproval(actor,beforeExtra,true));
        l.setBlock(extra,Blocks.AIR.defaultBlockState(),FLAGS);
        var ceiling=layout.at(14,10,8);
        var beforeReservation=ticket(actor);
        var reservation=land.reserve(context.town().id(),OWNER,Territory.Kind.STORAGE,List.of(ceiling));
        deny("reserved height",()->fixtureApproval(actor,beforeReservation,true));
        var cancel=Territory.class.getDeclaredMethod("cancelUnstarted",UUID.class,UUID.class);
        cancel.setAccessible(true);
        cancel.invoke(land,reservation,OWNER);
        var beforeCeiling=ticket(actor);
        l.setBlock(ceiling,Blocks.STONE.defaultBlockState(),FLAGS);
        deny("obstructed entrance",()->fixtureApproval(actor,beforeCeiling,true));
        l.setBlock(ceiling,Blocks.AIR.defaultBlockState(),FLAGS);
        var beforeDamage=ticket(actor);
        var oldBase=l.getBlockState(ORIGIN);
        l.setBlock(ORIGIN,Blocks.AIR.defaultBlockState(),FLAGS);
        deny("damaged I",()->fixtureApproval(actor,beforeDamage,true));
        l.setBlock(ORIGIN,oldBase,FLAGS);
        var beforeMarket=ticket(actor);
        core.setMarketZone(MarketZone.fromCorners(layout.at(7,0,0),layout.at(10,0,3),BOOK));
        deny("market",()->fixtureApproval(actor,beforeMarket,true));
        core.setMarketZone(market);
        require(YardLand.registered(l,BOOK)==null && old.equals(survey.at(intake)),"rejection changed title");

        var before=core.saveCustomOnly(l.registryAccess());
        var confirmed=ticket(actor);
        var id=fixtureApproval(actor,confirmed,true);
        require(id.equals(YardLand.registered(l,BOOK)) && land.parcel(id).cells().size()==1521
                && land.parcel(id).kind()==Territory.Kind.BUILDING && survey.at(intake)==null
                && original.equals(survey.at(layout.stock())),"bad handover");
        chest.setItem(0,new ItemStack(Items.STICK,7));
        chest.setChanged();
        deny("replay",()->fixtureApproval(actor,confirmed,true));
        actor.containerMenu=actor.inventoryMenu;
        require(id.equals(fixtureApproval(actor,LandBook.NONE,false)) && chest.countItem(Items.STICK)==7,"existing title");
        require(kept.size()==170 && core.isActivePost() && l.getBlockEntity(BOOK)==core
                && before.equals(core.saveCustomOnly(l.registryAccess())) && stock.countItem(Items.STICK)==3,"shop changed");
        kept.forEach((p,state)->require(l.getBlockState(p)==state && land.at(p)==null,"changed I "+p));
        result="FRONTIER T5 SEED PASS readiness=fixture retained=170 cells=1521 stock=3 intake=7 gallery=8 replay=blocked id="+id;
    }

    private static void resume(ServerLevel l) {
        var id=YardLand.registered(l,BOOK);
        var core=(FactoriaCoreBlockEntity)l.getBlockEntity(BOOK);
        require(id!=null && core.refresh() && core.isActivePost(),"missing title after restart");
        var layout=core.postLayout();
        var land=Territory.get(l);
        var actor=owner(l);
        var report=YardLand.preview(actor,BOOK);
        require(report.clear() && id.equals(report.parcel()),report.summary());
        require(id.equals(fixtureApproval(actor,LandBook.NONE,false)) && land.at(layout.at(14,10,8)).id().equals(id)
                && land.at(BOOK)==null && land.parcel(id).cells().size()==1521,"lost yard");
        require(((ChestBlockEntity)l.getBlockEntity(layout.at(6,1,10))).countItem(Items.STICK)==7
                && ((ChestBlockEntity)l.getBlockEntity(layout.stock())).countItem(Items.STICK)==3,"inventory changed");
        result="FRONTIER T5 RESUME PASS readiness=fixture stock=3 intake=7 id="+id;
    }

    private static void force(ServerLevel l,boolean enabled) {
        for (int x=114;x<=116;x++) for (int z=113;z<=115;z++) l.setChunkForced(x,z,enabled);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (phase==null || ticks<0) return;
        var level=event.getServer().overworld();
        try {
            if (++ticks==1) force(level,true);
            if (ticks<100) return;
            if (phase.equals("seed")) seed(level); else resume(level);
        } catch(Throwable failure) {
            result="ASSERTFAIL T5 "+phase+" "+failure;
            failure.printStackTrace();
        }
        ticks=-1;
        force(level,false);
        System.out.println(result);
    }
}
