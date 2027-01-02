package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.LandBook;
import frontier.LandSurvey;
import frontier.Frontier;
import frontier.FieldWork;
import frontier.FieldLayout;
import frontier.SettlementService;
import frontier.Territory;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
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
    private static int plantedAt,preparedAt;
    private static final BlockPos PLANT_BED=SOIL.south(2).west();
    private static final BlockPos DRY_BED=SOIL.east(8).south(4);
    private static final BlockPos GARDEN=BASE.offset(16,-1,10),TANK=GARDEN.north(3);
    private static BlockPos cropBed,neighbour;
    private static BlockEntity plant,otherPlant;
    private static BlockState underCrop,underNeighbour;
    private static CompoundTag supplies;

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

    private static LandBook.Request careRequest(LandBook.Action action,BlockPos end,BlockPos valve,UUID person,int bounds) {
        return new LandBook.Request(owner.containerMenu.containerId,action,valve,SOIL,end,person,0,bounds);
    }

    private static BlockEntity sow(BlockPos soil,String crop) {
        var position=owner.position();
        near(soil);
        owner.setItemInHand(InteractionHand.MAIN_HAND,item("tfc:seeds/"+crop));
        owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(soil).add(0,.4375,0),Direction.UP,soil,false));
        owner.setPos(position);
        var block=level.getBlockEntity(soil.above());
        require(owner.getMainHandItem().isEmpty() && block!=null,"real seed "+crop);
        return block;
    }

    private static LandBook.Request stop(BlockPos point,UUID order) {
        return new LandBook.Request(owner.containerMenu.containerId,CARE_STOP,SOIL,point,point,order,
                Territory.get(level).at(point).version(),0);
    }

    private static void dryField(NetworkBookF16 book,boolean remove) throws Exception {
        int menu=owner.containerMenu.containerId;
        var land=Territory.get(level);
        var p=FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,0,true),DRY_BED.north());
        if (remove) plot(DRY_BED);
        var list=new LandBook.Request(menu,CARE_LIST,p.anchor(),p.first(),p.last(),LandBook.NONE,0,FieldLayout.pack(p.code(),0));
        var opts=book.page(list,true).getList("Farmers",net.minecraft.nbt.Tag.TAG_COMPOUND);
        require(java.util.Arrays.equals(opts.getCompound(0).getLongArray("Valves"),new long[]{LandBook.DRY_FIELD.asLong()}),
                "dry layout offered a valve");
        var quote=new LandBook.Request(menu,CARE_QUOTE,p.valve(),p.first(),p.last(),farmer,0,
                FieldLayout.pack(p.code(),new LandBook.Moisture(0,100).pack()));
        var preview=book.page(quote,true);
        require(!preview.contains("Previous") && p.matches(preview.getLongArray("CareBeds")),"dry layout estimate "+preview);
        if (remove) {
            var obstacle=p.paths().getFirst().above();
            level.setBlock(obstacle,Blocks.STONE.defaultBlockState(),2);
            book.page(LandBook.careApproval(menu,preview),false);
            require(land.at(DRY_BED)==null,"blocked passage assigned land");
            level.setBlock(obstacle,Blocks.AIR.defaultBlockState(),2);
            preview=book.page(quote,true);
        }
        book.page(LandBook.careApproval(menu,preview),true);
        var dry=inspect(DRY_BED);
        var field=land.at(DRY_BED);
        require(dry.hasUUID("CareOrder") && dry.getBoolean("Dry") && !dry.contains("Outlet")
                && !dry.getString("Load").isBlank() && p.paths().stream().allMatch(tile->land.at(tile)==null),
                "dry inspection "+dry);
        page(DRY_BED,field,2,false);
        if (!remove) return;
        var wet=inspect(SOIL).getUUID("CareOrder");
        book.page(stop(DRY_BED,wet),false);
        var cancel=stop(DRY_BED,dry.getUUID("CareOrder"));
        book.page(cancel,true);
        book.page(cancel,false);
        require(land.at(DRY_BED).equals(field) && !inspect(DRY_BED).hasUUID("CareOrder")
                && wet.equals(inspect(SOIL).getUUID("CareOrder")),"stopped another field or removed property");
    }

    private static void garden(NetworkBookF16 book) throws Exception {
        int menu=owner.containerMenu.containerId;
        var land=Territory.get(level);
        var plan=FieldLayout.place(FieldLayout.code(FieldLayout.Design.GARDEN,0,false),GARDEN);
        var soil=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
        for (var bed:plan.beds()) {
            level.setBlock(bed.below(),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(bed,soil.defaultBlockState(),3);
        }
        var valve=Frontier.IRRIGATION_VALVE.get().defaultBlockState();
        var pipe=Frontier.IRRIGATION_PIPE.get().defaultBlockState();
        level.setBlock(GARDEN,valve,3);
        level.setBlock(GARDEN.north(),pipe,3);
        level.setBlock(GARDEN.north(2),pipe,3);
        LandSurvey.scan(context(),TANK,TANK,false);
        book.connect(TANK);
        var list=new LandBook.Request(menu,CARE_LIST,GARDEN,plan.first(),plan.last(),LandBook.NONE,0,
                FieldLayout.pack(plan.code(),0));
        require(book.page(list,false).getString("Error").contains("вентиль"),"wrong valve direction");
        level.setBlock(GARDEN,valve.setValue(BlockStateProperties.HORIZONTAL_FACING,plan.facing()),3);
        require(book.page(list,false).getString("Error").contains("Общий бак"),"shared tank served a layout");
        book.designate(TANK,TANK);
        var workers=book.page(list,true).getList("Farmers",net.minecraft.nbt.Tag.TAG_COMPOUND);
        require(java.util.Arrays.equals(workers.getCompound(0).getLongArray("Valves"),new long[]{GARDEN.asLong()}),
                "garden offered a different outlet");
        var quote=new LandBook.Request(menu,CARE_QUOTE,GARDEN,plan.first(),plan.last(),farmer,0,
                FieldLayout.pack(plan.code(),new LandBook.Moisture(0,100).pack()));
        var preview=book.page(quote,true);
        require(!preview.contains("Previous") && plan.matches(preview.getLongArray("CareBeds")),"garden beds "+preview);
        level.setBlock(GARDEN.north(),pipe.cycle(BlockStateProperties.HORIZONTAL_AXIS),3);
        require(book.page(LandBook.careApproval(menu,preview),false).getString("Error").contains("трубу")
                && land.at(GARDEN)==null,"pipe rotation did not invalidate the offer");
        level.setBlock(GARDEN.north(),pipe,3);
        book.page(LandBook.careApproval(menu,book.page(quote,true)),true);
        var bed=plan.beds().getFirst();
        var care=inspect(bed);
        require(care.getInt("Layout")==plan.code() && care.getInt("Beds")==8 && care.getLong("Outlet")==GARDEN.asLong()
                && plan.paths().stream().allMatch(tile->land.at(tile)==null)
                && land.at(GARDEN.north())==null && land.at(GARDEN.north(2))==null
                && land.at(GARDEN).kind()==Territory.Kind.WATER && land.at(bed).cells().size()==24
                && book.fieldStatus(bed).equals("Автополив выключен"),"garden rights "+care);
        book.page(stop(bed,care.getUUID("CareOrder")),true);
        require(inspect(cropBed).hasUUID("CareOrder"),"garden stop affected the existing field");
    }

    private static void assignThroughBook() throws Exception {
        var book=new NetworkBookF16(level,OUT);
        var list=careRequest(CARE_LIST,SOIL,SOIL,LandBook.NONE,0);
        var dry=book.page(list,true).getList("Farmers",net.minecraft.nbt.Tag.TAG_COMPOUND).getCompound(0);
        require(java.util.Arrays.equals(dry.getLongArray("Valves"),new long[]{LandBook.DRY_FIELD.asLong()}),"no dry choice");
        level.setBlock(OUT,Frontier.IRRIGATION_VALVE.get().defaultBlockState(),3);
        book.page(careRequest(CARE_LIST,SOIL.above(),SOIL,LandBook.NONE,0),false);
        var choices=book.page(list,true);
        var people=choices.getList("Farmers",net.minecraft.nbt.Tag.TAG_COMPOUND);
        var valves=people.getCompound(0).getLongArray("Valves");
        require(people.size()==1 && farmer.equals(people.getCompound(0).getUUID("Id"))
                && people.getCompound(0).getLong("Work")==FARM.asLong()
                && valves.length==2 && java.util.Arrays.stream(valves).anyMatch(v->v==OUT.asLong())
                && java.util.Arrays.stream(valves).anyMatch(v->v==LandBook.DRY_FIELD.asLong()),"field choices "+choices);
        int bounds=new LandBook.Moisture(0,100).pack();
        var quote=careRequest(CARE_QUOTE,SOIL,OUT,people.getCompound(0).getUUID("Id"),bounds);
        book.page(careRequest(CARE_QUOTE,SOIL,OUT,LandBook.NONE,bounds),false);
        book.page(careRequest(CARE_QUOTE,SOIL,OUT.west(),farmer,bounds),false);
        book.page(careRequest(CARE_QUOTE,SOIL,OUT,farmer,Integer.MAX_VALUE),false);
        var review=book.page(quote,true);
        var approval=LandBook.careApproval(quote.menu(),review);
        require(approval!=null && !review.contains("Previous")
                && review.getString("Estimate").equals(Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,OUT,false)),
                "wrong care review "+review);
        book.page(new LandBook.Request(quote.menu(),CARE_ASSIGN,OUT,SOIL,SOIL,farmer,approval.revision(),bounds-1),false);
        book.page(approval,false);
        approval=LandBook.careApproval(quote.menu(),book.page(quote,true));
        level.setBlock(OUT,Blocks.AIR.defaultBlockState(),3);
        level.setBlock(OUT,Frontier.IRRIGATION_VALVE.get().defaultBlockState(),3);
        book.page(approval,false);
        approval=LandBook.careApproval(quote.menu(),book.page(quote,true));
        var ground=level.getBlockState(SOIL.below());
        level.setBlock(SOIL.below(),Blocks.DIRT.defaultBlockState(),2);
        book.page(approval,false);
        level.setBlock(SOIL.below(),ground,2);
        review=book.page(quote,true);
        require(!review.contains("Previous"),"a preview or refusal created an order");
        approval=LandBook.careApproval(quote.menu(),review);
        book.page(approval,true);
        book.page(approval,false);
        require(inspect(SOIL).getLong("Outlet")==OUT.asLong()
                && book.fieldStatus(SOIL).equals("Автополив выключен"),"assignment missing from field");
        review=book.page(quote,true);
        require(review.getLong("Previous")==SOIL.asLong(),"no replacement warning");
        approval=LandBook.careApproval(quote.menu(),review);
        Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,OUT,true);
        var changed=Earthworks.status(owner,CORE,farmer,false);
        book.page(approval,false);
        require(changed.equals(Earthworks.status(owner,CORE,farmer,false)),"stale replacement");
        book.page(LandBook.careApproval(quote.menu(),book.page(quote,true)),true);
        require(!changed.equals(Earthworks.status(owner,CORE,farmer,false)),"replacement did not issue a new order");
        page(SOIL,Territory.get(level).at(SOIL),1,true);

        dryField(book,true);

        var found=SOIL.west(3);
        plot(found);
        LandSurvey.scan(context(),found,found,false);
        var survey=LandSurvey.get(level).at(found);
        var refused=book.page(new LandBook.Request(quote.menu(),CARE_LIST,found,found,found,LandBook.NONE,0,0),false);
        require(survey!=null && survey==LandSurvey.get(level).at(found)
                && refused.getString("Error").contains("Находка"),"survey protection "+refused);

        var mark=new LandBook.Request(quote.menu(),INSPECT,found,found,found,LandBook.NONE,0,0);
        var finding=book.page(mark,true);
        require(finding.hasUUID("Finding") && !finding.hasUUID("OldOrder"),"unexpected legacy field");
        book.page(new LandBook.Request(quote.menu(),REVISE,found,found,found,finding.getUUID("Finding"),
                finding.getLong("Version"),LandSurvey.Use.FIELD.ordinal()),true);
        require(LandSurvey.get(level).at(found).reviewed(),"outline not reviewed");
        book.page(new LandBook.Request(quote.menu(),CARE_LIST,found,found,found,LandBook.NONE,0,0),false);
        require(Territory.get(level).at(found)==null && !book.page(mark,true).hasUUID("OldOrder"),
                "review granted rights without a previous order");

        var fresh=SOIL.south(3).east();
        var road=fresh.east();
        var second=fresh.east(2);
        var bare=fresh.east(3);
        var outside=fresh.east(4);
        plot(fresh);plot(second);plot(outside);
        var land=Territory.get(level);
        var path=frontier.LandReview.road(owner,CORE,road.above(),road.above());
        book.page(new LandBook.Request(quote.menu(),CARE_LIST,road,road,road,LandBook.NONE,0,0),false);
        book.page(new LandBook.Request(quote.menu(),CARE_LIST,OUT,OUT,OUT.east(9),LandBook.NONE,0,0),false);
        var newPlot=new LandBook.Request(quote.menu(),CARE_QUOTE,OUT,outside,fresh,farmer,0,bounds);
        review=book.page(newPlot,true);
        require(land.at(fresh)==null && review.getLong("Previous")==SOIL.asLong()
                && review.getInt("Gaps")==2 && review.getInt("Outside")==1
                && java.util.Arrays.equals(review.getLongArray("CareBeds"),new long[]{fresh.asLong(),second.asLong()}),
                "incorrect coverage "+review);
        // Keep the count, height, layers and valve. One different bed still requires a new signature.
        var tilled=level.getBlockState(second);
        var stone=level.getBlockState(bare);
        level.setBlock(second,stone,2);
        level.setBlock(bare,tilled,2);
        book.page(LandBook.careApproval(newPlot.menu(),review),false);
        require(land.at(fresh)==null && land.at(bare)==null,"stale signature reserved new soil");
        level.setBlock(second,tilled,2);
        level.setBlock(bare,stone,2);
        book.page(LandBook.careApproval(newPlot.menu(),book.page(newPlot,true)),true);
        require(land.at(fresh)!=null && land.at(fresh).operator().equals(farmer)
                && land.at(fresh).equals(land.at(second)) && land.at(fresh).cells().size()==6
                && land.at(road).id().equals(path) && land.at(bare)==null && land.at(outside)==null
                && inspect(fresh).getLong("Outlet")==OUT.asLong() && inspect(second).getInt("Beds")==2,"sparse field");

        var cabbage=sow(SOIL,"cabbage");
        require(book.page(quote,true).getString("Estimate").contains("капуста")
                && level.getBlockEntity(SOIL.above())==cabbage,"cabbage estimate");
        try {
            Earthworks.plan(owner,CORE,farmer,SOIL,SOIL,0,100,OUT,false);
            throw new AssertionError("legacy excavation admitted a crop");
        } catch (IllegalArgumentException refusedSoil) {
            require(refusedSoil.getMessage().contains("Занята грядка"),"legacy preparation");
        }
        var beforeSowing=LandBook.careApproval(newPlot.menu(),book.page(newPlot,true));
        cropBed=fresh;
        neighbour=second;
        plant=sow(cropBed,"carrot");
        book.page(beforeSowing,false);
        level.setBlock(neighbour.above(),Blocks.WHITE_CARPET.defaultBlockState(),2);
        book.page(newPlot,false);
        level.setBlock(neighbour.above(),Blocks.AIR.defaultBlockState(),2);
        review=book.page(newPlot,true);
        require(review.getString("Estimate").contains("морковь") && review.getString("Estimate").contains("только полив"),
                "no planted restriction "+review);
        var single=LandBook.careApproval(newPlot.menu(),review);
        otherPlant=sow(neighbour,"cabbage");
        book.page(single,false);
        review=book.page(newPlot,true);
        require(mixed(review.getString("Estimate")),"mixed estimate "+review);
        book.page(LandBook.careApproval(newPlot.menu(),review),true);
        underCrop=level.getBlockState(cropBed.below());
        underNeighbour=level.getBlockState(neighbour.below());
        require(book.fieldStatus(cropBed).equals("Автополив выключен"),"care enabled automatic watering");
        plantedAt=ticks;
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
        require(inspect(OTHER).getString("Reason").contains("нет поручения"),"wrong field");
        require(inspect(MISSING).getString("Reason").contains("фермера"),"missing farmer");
        page(OTHER,land.at(OTHER),0,false);
        page(OTHER,field,0,false);
        page(SOIL,field,5,false);
        var cropType=Class.forName("frontier.FieldCrop");
        var direct=Earthworks.class.getDeclaredMethod("forecast",ServerPlayer.class,BlockPos.class,UUID.class,cropType);
        direct.setAccessible(true);
        var crops=List.of("CABBAGE","CARROT","BARLEY","TOMATO","PUMPKIN");
        for (int i=0;i<crops.size();i++) {
            require(cropType.getEnumConstants()[i].toString().equals(crops.get(i)),"crop ordinal changed");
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
        assignThroughBook();
        require(stores.equals(chest(FARM).saveWithoutMetadata(lookup)) && SettlementService.balance(context())==7
                && land.at(SOIL).id().equals(field.id()),"care changed supplies, cash or field identity");
        supplies=stores;
    }

    static boolean mixed(String status) {
        return status.contains("морковь × 1") && status.contains("капуста × 1")
                && status.contains("на всём участке только полив") && status.contains("Земляные работы приостановлены");
    }

    private static void checkPlanted() throws Exception {
        var status=Earthworks.status(owner,CORE,farmer,false);
        require(mixed(status) && level.getBlockEntity(cropBed.above())==plant
                && level.getBlockEntity(neighbour.above())==otherPlant && level.getBlockState(cropBed.below())==underCrop
                && level.getBlockState(neighbour.below())==underNeighbour
                && supplies.equals(chest(FARM).saveWithoutMetadata(level.registryAccess())),"planted site "+status);
        var book=new NetworkBookF16(level,OUT);
        int menu=owner.containerMenu.containerId;
        book.page(LandBook.plantQuote(menu,SOIL,page(cropBed,null,0,true),1),false);
        garden(book);
        plot(PLANT_BED);
        var request=new LandBook.Request(menu,CARE_QUOTE,OUT,PLANT_BED,PLANT_BED,farmer,0,
                new LandBook.Moisture(0,100).pack());
        book.page(LandBook.careApproval(menu,book.page(request,true)),true);
        dryField(book,false);
        preparedAt=ticks;
    }

    private static void plantThroughBook() throws Exception {
        var book=new NetworkBookF16(level,OUT);
        int menu=owner.containerMenu.containerId;
        var point=PLANT_BED.above();
        var quote=LandBook.plantQuote(menu,SOIL,page(point,null,0,true),16);
        var review=book.page(quote,true);
        require(review.getInt("Beds")==2 && review.getInt("Fields")==2 && review.getLong("Work")==FARM.asLong()
                && FieldWork.planView(level,farmer)==null
                && supplies.equals(chest(FARM).saveWithoutMetadata(level.registryAccess())),"preview wrote a job");
        var approval=LandBook.plantApproval(quote,review);
        chest(FARM).setItem(1,item(SEED));
        book.page(approval,false);
        chest(FARM).setItem(1,net.minecraft.world.item.ItemStack.EMPTY);
        var farm=chest(FARM);
        require(farm.getItem(3).isEmpty() && farm.getItem(4).isEmpty(),"test seed slots occupied");
        farm.setItem(1,item("tfc:seeds/tomato"));
        farm.setItem(3,item("tfc:seeds/pumpkin"));
        farm.setItem(4,item("minecraft:stick"));
        var recurring=book.page(quote,true);
        var note=recurring.getString("Estimate");
        require(note.contains("томат 1") && note.contains("тыква 1") && note.contains("с ячейки 3 · 1")
                && note.contains("последнего сбора") && note.contains("сборов с грядки 16 (1–16)")
                && note.contains("срок созревания с прогнозом погоды") && note.contains("пока растение живо")
                && note.contains("остановить сбор на отдельной грядке") && note.contains("Уже собранное фермер доставит")
                && !note.contains("сезон"),"repeating crops missing from quote "+note);
        farm.setItem(4,net.minecraft.world.item.ItemStack.EMPTY);
        book.page(LandBook.plantApproval(quote,recurring),false);
        for (int i:new int[]{1,3}) {
            approval=LandBook.plantApproval(quote,book.page(quote,true));
            farm.setItem(i,net.minecraft.world.item.ItemStack.EMPTY);
            book.page(approval,false);
        }
        require(supplies.equals(farm.saveWithoutMetadata(level.registryAccess())),"stock changed after refused orders");
        approval=LandBook.plantApproval(quote,book.page(quote,true));
        book.page(new LandBook.Request(menu,PLANT_ASSIGN,SOIL,point,point,approval.id(),approval.revision(),1),false);
        book.page(approval,false);
        approval=LandBook.plantApproval(quote,book.page(quote,true));
        inspect(PLANT_BED);
        book.page(approval,false);
        require(FieldWork.planView(level,farmer)==null,"stale job created");
        var forecast=page(point,Territory.get(level).at(PLANT_BED),1,true);
        require(quote.equals(LandBook.plantQuote(menu,SOIL,forecast,16)),"different field in forecast");
        approval=LandBook.plantApproval(quote,book.page(quote,true));
        var receipt=book.page(approval,true);
        require(LandBook.plantResult(quote,receipt,true),"job receipt");
        book.page(approval,false);
        var plan=FieldWork.planView(level,farmer);
        var progress=inspect(PLANT_BED).getString("Planting");
        var dry=inspect(DRY_BED);
        book.page(stop(DRY_BED,dry.getUUID("CareOrder")),false);
        require(plan!=null && plan.order().equals(receipt.getUUID("Order")) && plan.cycles()==16
                && plan.plots().size()==2 && plan.plots().stream().anyMatch(plot->plot.soil().equals(PLANT_BED))
                && plan.plots().stream().anyMatch(plot->plot.soil().equals(DRY_BED))
                && dry.getString("Planting").contains("цикл 1 из 16")
                && progress.contains("цикл 1 из 16") && page(point,Territory.get(level).at(point),0,true)
                        .getString("Forecast").contains(progress)
                && chest(FARM).getItem(1).isEmpty() && level.getBlockEntity(cropBed.above())==plant
                && level.getBlockEntity(neighbour.above())==otherPlant,"plant plan or status "+progress);
        outcome="PASS crops=5 wrongField=blocked noOutlet=blocked noFarmer=blocked stopped=blocked stock=unchanged"
                +" care=book replacement=confirmed valve=checked stale=blocked replay=blocked road=kept outside=skipped changedBeds=blocked planted=protected mixed=carrot,cabbage planting=book cycles=16 seedChange=blocked layouts=checked dry=kept fields=2 stop=separate wet=8 pipe=verified supportChange=blocked";
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(outcome)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) force(true);
            if (ticks<90) return;
            if (ticks==90) {
                start();
                level.setBlock(TANK.below(),Blocks.STONE.defaultBlockState(),2);
                level.setBlock(TANK,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("create:fluid_tank"))
                        .orElseThrow().defaultBlockState(),3);
            }
            if (ticks<130) return;
            require(ticks<1800,"immigration timeout");
            if (context().town().independent(farmer)==null) return;
            if (plantedAt==0) run();
            if (ticks-plantedAt<25) return;
            if (preparedAt==0) checkPlanted();
            if (ticks-preparedAt<45) return;
            plantThroughBook();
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
