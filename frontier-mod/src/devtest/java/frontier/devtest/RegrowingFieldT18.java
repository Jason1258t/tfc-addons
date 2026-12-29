package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FarmMarket;
import frontier.FieldWork;
import frontier.LandBook;
import frontier.Territory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.devtest.IrrigationW17.hydration;
import static frontier.devtest.IrrigationW17.now;
import static frontier.devtest.SupplyTest.*;

/** Disposable flat world per mode. Accelerate maturity or trigger TFC crop death. Never inject a harvest. */
@EventBusSubscriber(modid="frontier_devtest")
public final class RegrowingFieldT18 {
    private static final String PREFIX="FRONTIER REGROW18 ";
    private static final int MENU=58;
    private static final BlockPos PLANT=SOIL.above();
    private static final List<BlockPos> SIDES=Direction.Plane.HORIZONTAL.stream().map(PLANT::relative).toList();
    private static String mode,crop,result,seed,produce;
    private static long plantedAt,firstDue;
    private static boolean stopped,killed;
    private static boolean tomato;
    private static NetworkBookF16 book;
    private static BlockEntity stem,foreign;
    private static CompoundTag foreignUnit;
    private static BlockPos fruit;
    private static UUID order,actor,plantId;
    private static int prepared,sowed,supported,picked,broken,advanced,delivered,total,carrying;
    private static final List<CompoundTag> produced=new ArrayList<>();
    private static ItemEntity dropped;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-regrow18-test").requires(s->s.hasPermission(4));
        for (String action:new String[]{"tomato","pumpkin","dead"}) cmd.then(Commands.literal(action).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=action;
            tomato=mode.equals("tomato") || mode.equals("dead");
            crop=tomato?"tomato":"pumpkin";
            seed="tfc:seeds/"+crop;
            produce=tomato?"tfc:food/tomato":"tfc:pumpkin";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    // Observe the initiating hand before another listener consumes the interaction.
    // RETURN still checks the original plant, growth, real drops and number of interactions.
    @SubscribeEvent(priority=EventPriority.HIGHEST,receiveCanceled=true)
    public static void clicked(PlayerInteractEvent.RightClickBlock e) {
        if (actor==null || result!=null || level!=e.getLevel() || !actor.equals(e.getEntity().getUUID())) return;
        if (e.getHand()!=InteractionHand.MAIN_HAND) return;
        var held=e.getItemStack();
        if (PLANT.equals(e.getPos())) System.out.println(PREFIX+"plant click held="+held+" cancelled="+e.isCanceled());
        if (SOIL.equals(e.getPos()) && held.is(item(seed).getItem())) sowed++;
        if (PLANT.equals(e.getPos()) && held.is(Items.STICK)) supported++;
        if (PLANT.equals(e.getPos()) && held.isEmpty()) picked++;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void broken(BlockEvent.BreakEvent e) {
        if (actor==null || result!=null || level!=e.getLevel() || !actor.equals(e.getPlayer().getUUID())) return;
        if (e.getPos().equals(fruit) && level.getBlockEntity(PLANT)==stem && e.getState().is(block(produce))) broken++;
        else broken=-100;
    }

    // DecayingBlock.onRemove calls Helpers.spawnItem, outside the loot table.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void spawned(EntityJoinLevelEvent e) {
        if (fruit==null || result!=null || e.getLevel()!=level || !(e.getEntity() instanceof ItemEntity drop)
                || !fruit.equals(drop.blockPosition()) || !drop.getItem().is(item(produce).getItem())) return;
        if (dropped!=null || drop.getItem().getCount()!=1 || !produced.getLast().equals(drop.getItem().save(level.registryAccess())))
            broken=-100;
        dropped=drop;
    }

    private static Class<?> tfc(String suffix) throws ClassNotFoundException {
        return Class.forName("net.dries007.tfc."+suffix);
    }

    private static Block block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).orElseThrow();
    }

    private static void prepare() throws Exception {
        plot(SOIL);
        level.setBlock(SOIL.below(2),Blocks.STONE.defaultBlockState(),2);
        // A single registered bed with four unclaimed, non-farmland neighbours inside town.
        var dirt=block("tfc:dirt/mollisol").defaultBlockState();
        var substrate=TagKey.create(Registries.BLOCK,ResourceLocation.parse("tfc:spreading_fruit_grows_on"));
        for (var p:SIDES) {
            level.setBlockAndUpdate(p.below(),dirt);
            require(level.getBlockState(p.below()).is(substrate) && level.isEmptyBlock(p)
                    && Territory.get(level).at(p)==null && Territory.get(level).at(p.below())==null,"neighbour "+p);
        }
        var range=tfc("common.blocks.crop.CropBlock").getMethod("getClimateRange").invoke(block("tfc:crop/"+crop));
        var fits=range.getClass().getMethod("checkBoth",int.class,float.class,boolean.class);
        var clock=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        long initial=now();
        for (int step=0;step<12;step++) {
            long candidate=initial+6000L*step;
            float t=temperature(candidate);
            for (var layer:List.of(Blocks.DIRT,Blocks.GRAVEL,Blocks.CLAY)) {
                level.setBlock(SOIL.below(),layer.defaultBlockState(),2);
                int h=hydration(SOIL,candidate);
                if (!(boolean)fits.invoke(range,h,t,false)) continue;
                if (step!=0) clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,candidate-initial);
                require(now()==candidate && hydration(SOIL,candidate)==h,"wrong date or moisture");
                System.out.println(PREFIX+mode+" date="+candidate+" temperature="+t+" hydration="+h+" layer="+layer);
                near(FARM);
                owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
                require(chest(FARM).isEmpty() && FarmMarket.views(level,farmer).isEmpty(),"unexpected inventory");
                chest(FARM).setItem(1,item(seed));
                if (tomato) chest(FARM).setItem(2,new ItemStack(Items.STICK));
                Earthworks.plan(owner,CORE,farmer,List.of(SOIL),0,100,null,true);
                prepared=ticks;
                return;
            }
        }
        throw new AssertionError("no date in "+range+" near "+SOIL);
    }

    private static CompoundTag inspect() throws Exception {
        return book.page(new LandBook.Request(MENU,LandBook.Action.INSPECT,SOIL,SOIL,SOIL,LandBook.NONE,0,0),true);
    }

    private static void assign() throws Exception {
        var page=inspect();
        var quote=LandBook.plantQuote(MENU,SOIL,page,1,false,true);
        require(quote!=null,"missing plant action "+page);
        var preview=book.page(quote,true);
        var signature=LandBook.plantApproval(quote,preview);
        require(signature!=null && preview.getInt("Beds")==1 && preview.getInt("Cycles")==1 && preview.getBoolean("Surplus"),"estimate "+preview);
        // Both costs are part of the signed stock, even when a harvest needs no second seed.
        int slot=tomato?2:1;
        var removed=chest(FARM).removeItem(slot,1);
        book.page(signature,false);
        require(FieldWork.planView(level,farmer)==null && !removed.isEmpty(),"obsolete quote accepted");
        chest(FARM).setItem(slot,removed);
        book.page(signature,false);
        signature=LandBook.plantApproval(quote,book.page(quote,true));
        var receipt=book.page(signature,true);
        require(LandBook.plantResult(quote,receipt,true) && receipt.getInt("Beds")==1,"receipt "+receipt);
        order=receipt.getUUID("Order");
        book.page(signature,false);
        require(chest(FARM).countItem(item(seed).getItem())==1 && chest(FARM).countItem(Items.STICK)==(tomato?1:0),
                "signature spent seed or stick");
        actor=UUID.nameUUIDFromBytes(("frontier:field/"+farmer).getBytes(StandardCharsets.UTF_8));
    }

    private static CompoundTag fresh(ItemStack stack) {
        require(stack.is(item(produce).getItem()),"wrong product "+stack);
        var unit=(CompoundTag)stack.copyWithCount(1).save(level.registryAccess());
        var tag=unit.getCompound("components").getCompound("tfc:food");
        require(tag.contains("creation_date",Tag.TAG_LONG) && tag.getLong("creation_date")>=0,"missing TFC date "+tag);
        return unit;
    }

    private static CompoundTag marker(BlockEntity target,String key) {
        return target.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getCompound(key);
    }

    private static void plant() {
        var state=level.getBlockState(PLANT);
        require(state.is(block("tfc:crop/"+crop)) && stem!=null && stem==level.getBlockEntity(PLANT) && !stem.isRemoved()
                && sowed==1 && supported==(tomato?1:0) && chest(FARM).countItem(item(seed).getItem())==0
                && chest(FARM).countItem(Items.STICK)==0,"plant/inputs "+state+" sow="+sowed+" support="+supported);
        if (tomato) {
            var top=level.getBlockState(PLANT.above());
            var properties=state.getBlock().getStateDefinition();
            var stick=properties.getProperty("stick");
            var part=properties.getProperty("part");
            require(top.is(state.getBlock()) && Boolean.TRUE.equals(state.getValue(stick)) && Boolean.TRUE.equals(top.getValue(stick))
                    && "bottom".equalsIgnoreCase(state.getValue(part).toString()) && "top".equalsIgnoreCase(top.getValue(part).toString()),
                    "support lost "+state+" "+top);
        } else {
            var tag=marker(stem,"FrontierPumpkinStem");
            if (plantId==null) plantId=tag.getUUID("Plant");
            require(order.equals(tag.getUUID("Order")) && plantId.equals(tag.getUUID("Plant")),"changed stem "+tag);
        }
    }

    private static float growth() throws Exception {
        return (float)tfc("common.blockentities.CropBlockEntity").getMethod("getGrowth").invoke(stem);
    }

    private static CompoundTag pumpkin(BlockEntity be) throws Exception {
        return fresh((ItemStack)tfc("common.blockentities.DecayingBlockEntity").getMethod("getStack").invoke(be));
    }

    // Only after the second native fruit has appeared. An ordinary placement beside it
    // must not acquire the stem's identity or be broken on behalf of this farmer.
    private static void placeOther() throws Exception {
        var pos=SIDES.stream().filter(p->level.isEmptyBlock(p) && level.getEntities(null,new AABB(p)).isEmpty())
                .findFirst().orElseThrow();
        var hand=InteractionHand.MAIN_HAND;
        require(owner.getItemInHand(hand).isEmpty(),"owner hand");
        owner.setPos(Vec3.atBottomCenterOf(pos.offset(pos.subtract(PLANT))));
        owner.setItemInHand(hand,item(produce));
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(pos),Direction.UP,pos.below(),false);
        var placed=owner.gameMode.useItemOn(owner,level,owner.getItemInHand(hand),hand,hit);
        near(FARM);
        foreign=level.getBlockEntity(pos);
        require(placed.consumesAction() && owner.getItemInHand(hand).isEmpty() && foreign!=null
                && level.getBlockState(pos).is(block(produce)),"owner placement "+placed+" "+pos);
        foreignUnit=pumpkin(foreign);
        System.out.println(PREFIX+"ordinary owner fruit="+pos+" farmer fruit="+fruit);
    }

    private static void untouched() throws Exception {
        var pos=foreign.getBlockPos();
        require(!foreign.isRemoved() && level.getBlockEntity(pos)==foreign && level.getBlockState(pos).is(block(produce))
                && !foreign.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).contains("FrontierPumpkinFruit")
                && foreignUnit.equals(pumpkin(foreign)),"owner fruit changed "+pos);
    }

    private static void mature() throws Exception {
        var state=level.getBlockState(PLANT);
        var type=tfc("common.blocks.crop.CropBlock");
        var entity=tfc("common.blockentities.CropBlockEntity");
        require(growth()<1f && SIDES.stream().allMatch(level::isEmptyBlock),"already ripe or occupied");
        entity.getMethod("setGrowth",float.class).invoke(stem,1f);
        entity.getMethod("setYield",float.class).invoke(stem,1f);
        var tick=type.getDeclaredMethod("postGrowthTick",Level.class,BlockPos.class,BlockState.class,entity);
        tick.setAccessible(true);
        tick.invoke(state.getBlock(),level,PLANT,state,stem);
        stem.setChanged();
        plant();
        if (tomato) {
            var age=(IntegerProperty)type.getMethod("getAgeProperty").invoke(state.getBlock());
            require(growth()==1f && level.getBlockState(PLANT).getValue(age)==(int)type.getMethod("getMaxAge").invoke(state.getBlock()),
                    "did not ripen "+level.getBlockState(PLANT));
        } else {
            var fruits=SIDES.stream().filter(p->level.getBlockState(p).is(block(produce))).toList();
            require(fruits.size()==1 && growth()>=.6f && growth()<=.72f,"natural fruit "+fruits+" growth="+growth());
            fruit=fruits.getFirst();
            var be=level.getBlockEntity(fruit);
            var tag=marker(be,"FrontierPumpkinFruit");
            require(plantId.equals(tag.getUUID("Plant")) && order.equals(tag.getUUID("Order"))
                    && tag.getLong("Stem")==PLANT.asLong() && tag.getLong("Fruit")==fruit.asLong(),"fruit marker "+tag);
            produced.add(pumpkin(be));
            if (delivered==1) placeOther();
            dropped=null;
        }
        System.out.println(PREFIX+mode+" maturityFixture="+(++advanced)+" sameBE=true postGrowthTick=true fruit="+fruit
                +" growth="+growth()+" state="+level.getBlockState(PLANT));
    }

    private static float temperature(long tick) throws Exception {
        var clock=tfc("util.calendar.Calendars").getField("SERVER").get(null);
        return (float)tfc("util.climate.Climate").getMethod("getInstantTemperature",Level.class,BlockPos.class,
                tfc("util.calendar.ICalendar"),long.class).invoke(null,level,PLANT,clock,tick);
    }

    // Only compare like-for-like forecasts: one dry bed, a frozen calendar, flat biome weather
    // and no supply of a nutrient this crop consumes. TFC can produce other nutrients.
    private static void forecast() throws Exception {
        var card=checkCard("").getCompound("FieldCare");
        long due=card.getLong("HarvestDue"),now=now();
        float fraction=growth(),t=temperature(now);
        int h=hydration(SOIL,now);
        var data=level.getBlockEntity(SOIL).saveWithoutMetadata(level.registryAccess());
        var type=tfc("common.blocks.crop.CropBlock");
        for (String key:List.of("n","p","k")) {
            float use=(float)type.getMethod("get"+key.toUpperCase(java.util.Locale.ROOT)+"ForGrowth")
                    .invoke(level.getBlockState(PLANT).getBlock());
            require(data.contains(key,Tag.TAG_FLOAT) && (use<=0 || data.getFloat(key)==0),"unexpected nutrients "+data);
        }
        String info="crop="+crop+" delivered="+delivered+" now="+now+" due="+due+" initial="+(delivered==0?due:firstDue)
                +" growth="+fraction+" npk="+data.getFloat("n")+"/"+data.getFloat("p")+"/"+data.getFloat("k")
                +" temp="+t+" hydration="+h+" forecast="+card.getString("Forecast");
        require(due>now && temperature(due)==t && hydration(SOIL,due)==h && !card.getString("Forecast").isBlank(),info);
        if (delivered==0) {
            require(fraction==0f,info);
            firstDue=due;
            plantedAt=now;
        } else {
            require(now==plantedAt && fraction>=.5f && fraction<1f && due<firstDue,info);
        }
        System.out.println(PREFIX+info);
    }

    private static CompoundTag checkCard(String finish) throws Exception {
        var page=inspect();
        var card=page.getCompound("FieldCare");
        require(order.equals(card.getUUID("HarvestOrder")) && card.getLong("HarvestSoil")==SOIL.asLong()
                && card.getLong("HarvestDue")>0 && card.contains("Harvests",Tag.TAG_INT) && card.getInt("Harvests")==delivered
                && card.contains("Finish",Tag.TAG_STRING) && card.getString("Finish").equals(finish)
                && card.getBoolean("CanStop")==finish.isEmpty()
                && (LandBook.stopHarvest(MENU,SOIL,page)!=null)==finish.isEmpty(),"harvest card "+card);
        return page;
    }

    private static void stop() throws Exception {
        var q=LandBook.stopHarvest(MENU,SOIL,checkCard(""));
        book.page(new LandBook.Request(MENU,q.action(),q.center(),SOIL.east(),SOIL.east(),q.id(),q.revision(),q.choice()),false);
        book.page(q,false); // A tampered address must consume the pending signature.
        q=LandBook.stopHarvest(MENU,SOIL,checkCard(""));
        var receipt=book.page(q,true);
        require(LandBook.harvestStopped(q,receipt) && order.equals(receipt.getUUID("Order")) && receipt.getLong("Pos")==SOIL.asLong(),"stop "+receipt);
        book.page(q,false);
        checkCard("STOPPED");
        var plan=FieldWork.planView(level,farmer);
        var returning=plan.plots().getFirst();
        require(!plan.done() && order.equals(plan.order()) && plan.completed()==1 && returning.phase().equals("RETURN")
                && returning.food()==carrying && chest(FARM).countItem(item(produce).getItem())==total,"lost cargo "+plan);
        stopped=true;
        System.out.println(PREFIX+"stop=RETURN wrongAddress=blocked replay=blocked loaded="+carrying);
    }

    private static void death(FieldWork.PlanView plan,FieldWork.View j) throws Exception {
        if (!killed) {
            plant();
            forecast();
            var state=level.getBlockState(PLANT);
            tfc("common.blocks.crop.ClimbingCropBlock").getMethod("die",Level.class,BlockPos.class,BlockState.class,boolean.class)
                    .invoke(state.getBlock(),level,PLANT,state,false);
            require(level.getBlockState(PLANT).is(block("tfc:dead_crop/tomato")),"no dead tomato");
            killed=true;
            return;
        }
        require(plan.done() && j.phase().equals("DONE") && j.status().equals("DEAD") && plan.completed()==0
                && sowed==1 && picked==0 && broken==0 && level.getBlockState(PLANT).is(block("tfc:dead_crop/tomato"))
                && chest(FARM).isEmpty() && FarmMarket.views(level,farmer).isEmpty(),"wrong death result "+plan);
        checkCard("DEAD");
        result="PASS dead crop=tomato finish=DEAD deliveries=0";
    }

    private static void watch() throws Exception {
        if (level.getGameTime()%20!=0) return;
        var plan=FieldWork.planView(level,farmer);
        var npc=level.getEntity(farmer);
        require(npc!=null && plan!=null && order.equals(plan.order()) && plan.plots().size()==1 && plan.cycles()==1,"order "+plan);
        var j=plan.plots().getFirst();
        if (ticks%180<20) System.out.println(PREFIX+mode+" ticks="+ticks+" npc="+npc.position()+" "+plan);
        require(!j.phase().equals("HELD") && !j.phase().equals("SKIPPED") && broken>=0,"field "+plan);
        if (stem==null && j.phase().equals("GROW")) {
            require(j.age()==0 && npc.distanceToSqr(Vec3.atCenterOf(SOIL))<=3.24,"sowing "+plan);
            stem=level.getBlockEntity(PLANT);
        }
        if (stem!=null) {
            if (mode.equals("dead")) {
                death(plan,j);
                return;
            }
            plant();
        }
        if (j.phase().equals("RETURN") && carrying==0) {
            require(advanced==delivered+1 && j.seeds()==0 && j.crop().equals(crop)
                    && picked==(tomato?advanced:0) && broken==(tomato?0:advanced)
                    && (tomato?j.food()>=5 && j.food()<=6 && growth()>=.5f && growth()<=.6f:
                    j.food()==1 && level.isEmptyBlock(fruit) && dropped!=null && dropped.isRemoved()),"wrong harvest "+j+" growth="+growth()+" picked="+picked+" broken="+broken);
            carrying=j.food();
            if (advanced==2) stop();
            System.out.println(PREFIX+"return "+j+" fruit="+fruit+" picked="+picked+" broken="+broken);
        }
        if (plan.completed()!=delivered) {
            require(plan.completed()==delivered+1 && carrying>0 && plan.done()==(delivered==1)
                    && j.phase().equals(delivered==0?"GROW":"DONE") && npc.distanceToSqr(Vec3.atCenterOf(FARM))<=3.24,
                    "bad delivery "+plan);
            total+=carrying;
            carrying=0;
            delivered++;
            var expected=new ArrayList<>(produced);
            for (int slot=2;slot<chest(FARM).getContainerSize();slot++) {
                var stack=chest(FARM).getItem(slot);
                if (!stack.isEmpty()) {
                    var actual=fresh(stack);
                    if (!tomato) for (int n=0;n<stack.getCount();n++)
                        require(expected.remove(actual),"changed pumpkin "+actual);
                }
            }
            require(expected.isEmpty() && chest(FARM).getItem(1).isEmpty() && FarmMarket.views(level,farmer).isEmpty(),"reserved slot or offer");
            System.out.println(PREFIX+"delivery="+delivered+" phase="+j.phase()+" total="+total+" sameBE=true");
        }
        require(chest(FARM).getItem(0).isEmpty() && chest(FARM).countItem(item(produce).getItem())==total,
                "unexpected sale or stock "+plan);
        if (j.phase().equals("GROW") && advanced==delivered) {
            forecast();
            mature();
        }
        if (foreign!=null) untouched();
        if (plan.done()) {
            checkCard("STOPPED");
            require(stopped && delivered==2 && advanced==2 && "STOPPED".equals(j.status())
                    && Territory.get(level).at(SOIL).operator().equals(farmer)
                    && tomato==(foreign==null) && SIDES.stream().allMatch(p->Territory.get(level).at(p)==null
                    && (level.isEmptyBlock(p) || foreign!=null && p.equals(foreign.getBlockPos()))),"completion "+plan);
            result="PASS "+mode+" cycles=1 deliveries=2 finish=STOPPED stop=RETURN seed=1 sameBE=true market=0 support="+supported+" picked="+picked
                    +" broken="+broken+" food="+total+(tomato?"":" foreign=kept");
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post e) {
        if (mode==null || result!=null) return;
        level=e.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,SOIL);
                book.force();
            }
            if (ticks<90) return;
            if (ticks>=4200) throw new AssertionError("timeout "+FieldWork.planView(level,farmer));
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (prepared==0) prepare();
            if (ticks-prepared<60) return;
            if (order==null) assign();
            watch();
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
