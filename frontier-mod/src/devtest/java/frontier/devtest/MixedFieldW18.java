package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FieldWork;
import frontier.LandBook;
import frontier.Frontier;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;

import static frontier.devtest.IrrigationW17.*;
import static frontier.devtest.SupplyTest.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

/** One standing order. A third, planted bed is within reach but outside the owner's selection. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MixedFieldW18 {
    private static final String PREFIX="FRONTIER MIXED18 ";
    private static final String CARROTS="tfc:seeds/carrot";
    private static final BlockPos SECOND=SOIL.west(2);
    private static final List<BlockPos> BEDS=List.of(SOIL,SECOND);
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static String mode,result;
    private static NetworkBookF16 book;
    private static UUID care,planting;
    private static BlockPos cutting;
    private static int harvested;
    private static long first;
    private static BlockPos firstSown;
    private static int switched;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-mixed18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"start","farmer"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=action;
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    private static boolean crop(BlockPos soil,String id) {
        return level.getBlockState(soil.above()).is(BuiltInRegistries.BLOCK
                .getOptional(ResourceLocation.parse("tfc:crop/"+id)).orElseThrow())
                && level.getBlockEntity(soil.above())!=null;
    }

    private static void sow(BlockPos soil,String id) {
        near(soil);
        owner.setItemInHand(HAND,item("tfc:seeds/"+id));
        owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),HAND,
                new BlockHitResult(Vec3.atCenterOf(soil).add(0,.4375,0),Direction.UP,soil,false));
        require(owner.getMainHandItem().isEmpty() && crop(soil,id),"sowing "+soil+" "+id);
    }

    @SubscribeEvent public static void drops(BlockDropsEvent event) {
        if (cutting==null || event.getBreaker()!=owner || event.getLevel()!=level || !cutting.equals(event.getPos())) return;
        for (var entity:event.getDrops()) if (entity.getItem().is(item(FOOD).getItem()))
            harvested+=entity.getItem().getCount();
    }

    private static void cut(BlockPos soil) throws Exception {
        near(soil);
        // Only the two cabbage harvests in the short switching test use a maturity fixture.
        mature(soil.above());
        int before=harvested;
        cutting=soil.above();
        try {
            require(owner.gameMode.destroyBlock(cutting) && level.isEmptyBlock(cutting)
                    && harvested>before,"no cabbage drops "+soil);
        } finally {cutting=null;}
    }

    private static void begin() throws Exception {
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(48,owner.getInventory(),CORE);
        book.scan();
        book.connect(TANK);
        book.designate(TANK,TANK);
        require(tank().fill(new FluidStack(Fluids.WATER,1000),EXECUTE)==1000,"short fill");
        for (var p:List.of(SOIL,SECOND,CONTROL))
            require(hydration(p,now())==dry && wet>=15 && wet<=65,"climate "+p+" "+dry+"/"+wet);
        Earthworks.plan(owner,CORE,farmer,BEDS,wet,wet,OUT,true);
        require(Territory.get(level).at(CONTROL)==null,"control claimed");
        sow(CONTROL,"carrot");
        if (mode.equals("start")) for (var p:BEDS) sow(p,"cabbage");
        owner.setItemInHand(HAND,item(SEED));
        turn();
        owner.setItemInHand(HAND,ItemStack.EMPTY);
        require(owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),HAND,
                new BlockHitResult(Vec3.atCenterOf(OUT),Direction.UP,OUT,false)).consumesAction(),"empty hand");
        near(FARM);
        var order=level.getBlockEntity(OUT).saveWithoutMetadata(level.registryAccess()).getCompound("IrrigationOrder");
        require(order.hasUUID("Care") && remaining()==1000,"no standing order or instant spending "+order);
        care=order.getUUID("Care");
        first=now();
    }

    private static void checkBed(BlockPos soil,int count,boolean watered) throws Exception {
        var n=level.getBlockEntity(soil).saveWithoutMetadata(level.registryAccess()).getCompound("FrontierWater");
        var starts=n.getLongArray("Starts");
        int h=hydration(soil,now());
        require(starts.length==count && h==(watered?wet:dry),"history "+soil+" count="+count+" h="+h+" "+n);
        for (int i=0;i<starts.length;i++) require(starts[i]==first+6000L*i,"wrong interval "+n);
    }

    private static void balance(int round,boolean both) throws Exception {
        var valve=level.getBlockEntity(OUT).saveWithoutMetadata(level.registryAccess());
        var order=valve.getCompound("IrrigationOrder");
        var residual=FluidStack.parseOptional(level.registryAccess(),valve.getCompound("Water"));
        int expected=1000-50*round+(both?0:25);
        int stock=remaining();
        String status=book.fieldStatus(SOIL);
        require(order.hasUUID("Care") && order.getUUID("Care").equals(care)
                && !order.getBoolean("BeforeSowing") && residual.isEmpty() && stock==expected
                && valve.getInt("LastCost")==(both?50:25),"round="+round+" stock="+stock+" "+valve+" "+status);
        checkBed(SOIL,round,true);
        checkBed(SECOND,both?round:round-1,both);
        checkBed(CONTROL,0,false);
        require(crop(CONTROL,"carrot"),"unselected crop lost");
        System.out.println(PREFIX+mode+" round="+round+" water="+stock+" status="+status);
    }

    private static void advance(int round) throws Exception {
        StandCalendar.set(level,1200+6000*round);
        require(now()==first+6000L*round && hydration(SOIL,now())==dry
                && hydration(SECOND,now())==dry,"did not expire at "+now());
    }

    private static void changeCrops(int elapsed) throws Exception {
        if (elapsed==60) {
            require(crop(SOIL,"cabbage") && crop(SECOND,"cabbage"),"initial cabbage row");
            balance(1,true);
            cut(SOIL);
            sow(SOIL,"carrot");
            near(FARM);
        }
        if (elapsed==100) {
            balance(1,true);
            advance(1);
        }
        if (elapsed==160) {
            require(crop(SOIL,"carrot") && crop(SECOND,"cabbage"),"mixed row");
            balance(2,true);
            cut(SECOND);
            near(FARM);
            advance(2);
        }
        if (elapsed==220) {
            require(crop(SOIL,"carrot") && level.isEmptyBlock(SECOND.above()),"carrot and bare bed");
            balance(3,false);
            result="PASS start cabbage=2 mixed=2 carrot=1 bare=0 control=0 water=1000-950-900-875 dry="+dry+" wet="+wet;
        }
    }

    private static void stock(int cabbage,int carrot) {
        var bin=chest(FARM);
        require(bin.countItem(item(SEED).getItem())==cabbage && bin.countItem(item(CARROTS).getItem())==carrot
                && bin.countItem(item(FOOD).getItem())==0 && bin.countItem(item("tfc:food/carrot").getItem())==0,
                "unexpected farm stock "+bin.saveCustomOnly(level.registryAccess()));
    }

    private static void farmerChoice(int elapsed) throws Exception {
        if (elapsed<60) return;
        if (elapsed==60) {
            balance(1,true);
            for (var soil:BEDS) require(level.isEmptyBlock(soil.above()),"not a pre-sowing dose");
            var bin=chest(FARM);
            require(bin.isEmpty(),"farm chest not empty");
            bin.setItem(1,item(SEED).copyWithCount(2));
            bin.setItem(2,item(CARROTS).copyWithCount(2));
            bin.setChanged();
            stock(2,2);
            int menu=owner.containerMenu.containerId;
            var inspect=new LandBook.Request(menu,LandBook.Action.INSPECT,SOIL,SOIL,SOIL,LandBook.NONE,0,0);
            var request=LandBook.plantQuote(menu,SOIL,book.page(inspect,true),1);
            require(request!=null,"missing planting button");
            var quote=book.page(request,true);
            var confirm=LandBook.plantApproval(request,quote);
            require(confirm!=null && quote.getInt("Beds")==2 && FieldWork.planView(level,farmer)==null,"bad quote "+quote);
            stock(2,2);
            var receipt=book.page(confirm,true);
            require(LandBook.plantResult(request,receipt,true),"bad receipt "+receipt);
            planting=receipt.getUUID("Order");
            book.page(confirm,false);
            var status=book.page(inspect,true).getCompound("FieldCare").getString("Planting");
            require(status.contains("цикл 1 из 1"),"missing cycle "+status);
            stock(2,2);
        }
        var plan=FieldWork.planView(level,farmer);
        require(plan!=null && plan.order().equals(planting) && plan.plots().size()==2
                && plan.completed()==0,"lost or completed field plan "+plan);
        if (elapsed%200==0) System.out.println(PREFIX+mode+" "+plan);
        int growing=0;
        for (var bed:plan.plots()) {
            require(!bed.phase().equals("HELD"),"field held "+bed);
            if (!bed.phase().equals("GROW")) continue;
            growing++;
            require(BEDS.contains(bed.soil()) && crop(bed.soil(),bed.crop()),"missing actual crop "+bed);
            if (firstSown==null) {
                require(bed.crop().equals("cabbage"),"unexpected first choice "+bed);
                stock(1,2);
                firstSown=bed.soil();
                System.out.println(PREFIX+mode+" first="+bed+" seeds=1,2");
            }
        }
        if (growing<2) return;
        stock(1,1);
        var other=firstSown.equals(SOIL)?SECOND:SOIL;
        require(crop(firstSown,"cabbage") && crop(other,"carrot"),"unbalanced planting "+plan);
        if (switched==0) {
            // Seeds of both kinds remained available. Only the farmer changed the two selected beds.
            System.out.println(PREFIX+mode+" mixed="+plan+" seeds=1,1");
            balance(1,true);
            advance(1);
            switched=ticks;
            return;
        }
        if (ticks-switched<60) return;
        balance(2,true);
        require(plan.plots().stream().allMatch(b->b.hydration()==wet),"farmer saw dry beds "+plan);
        result="PASS farmer book=confirmed replay=blocked choice=cabbage-carrot seeds=2,2-1,2-1,1 prewater=50 mixed=50 control=0 water=1000-950-900 dry="
                +dry+" wet="+wet;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (mode==null || result!=null) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,TANK);
                book.force();
            }
            if (ticks<90) return;
            require(ticks<(mode.equals("farmer")?3000:600),"timeout");
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (ready==0) {
                PipeW18.prepareLine();
                level.setBlockAndUpdate(OUT,Frontier.IRRIGATION_VALVE.get().defaultBlockState());
            }
            if (ticks<ready) return;
            if (ticks==ready) begin();
            if (mode.equals("farmer")) farmerChoice(ticks-ready);
            else changeCrops(ticks-ready);
            if (result==null) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL "+mode+" ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
