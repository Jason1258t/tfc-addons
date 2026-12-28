package frontier.devtest;

import com.google.gson.JsonElement;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import frontier.*;
import frontier.materials.*;
import frontier.materials.Materials.*;
import java.util.*;
import net.minecraft.commands.Commands;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.materials.BlockPalette.*;

@EventBusSubscriber(modid="frontier_devtest")
public final class D1PostTest {
    private static final UUID OWNER=UUID.fromString("04716434-dbbe-41ac-afac-42825a07d116");
    private static final UUID OTHER=UUID.fromString("07390c34-6d09-4ac8-965a-3b08258bf25c");
    private static final String P="minecraft:paper", C="tfc:metal/ingot/copper", B="tfc:wood/planks/maple";
    private static final InteractionHand HAND=InteractionHand.MAIN_HAND;
    private static void check(boolean ok,String label) { if(!ok) throw new IllegalStateException(label); }
    private final ServerLevel level;
    private final ServerPlayer owner,other;
    private final Materials matrix;
    private final BlockPos origin;
    private int turn;
    // Keep the second settlement's XZ border disjoint even though the test builds on four floors.
    private BlockPos p(int x,int y,int z) {
        return at(origin.above(15*turn).west(turn==2?1:0),D0Project.rotate(x,y,z,turn));
    }
    private D1PostTest(ServerLevel level) {
        this.level=level;
        matrix=load(level);
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"PostOwner"));
        other=FakePlayerFactory.get(level,new GameProfile(OTHER,"PostVisitor"));
        origin=level.getSharedSpawnPos().above(50);
    }
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var command=Commands.literal("frontierd1").requires(src->src.hasPermission(2));
        for (String step:List.of("seed","settle","restart")) command.then(Commands.literal(step).executes(ctx->{
            var src=ctx.getSource();
            try {
                String summary=new D1PostTest(src.getLevel()).run(step);
                String msg="FRONTIER D1 "+step+" PASS "+summary;
                System.out.println(msg); src.sendSuccess(()->Component.literal(msg),false);return 1;
            } catch(Throwable t) {
                t.printStackTrace();
                String msg="ASSERTFAIL D1 "+step+" "+t;
                System.out.println(msg);src.sendFailure(Component.literal(msg));return 0;
            }
        }));
        event.getDispatcher().register(command);
    }

    private static ItemStack item(String id) {
        return id.isEmpty()?ItemStack.EMPTY:new ItemStack(BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow());
    }
    private ItemStack candidate(String name,Item expected,String... inputs) {
        var grid=CraftingInput.of(3,3,Arrays.stream(inputs).map(D1PostTest::item).toList());
        var collision=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level);
        check(collision.isEmpty(),"recipe conflict "+collision);
        var json=D0Project.read("/d1/"+name+".json",JsonElement.class);
        var recipe=(CraftingRecipe)Recipe.CODEC.parse(level.registryAccess().createSerializationContext(JsonOps.INSTANCE),json).getOrThrow();
        check(recipe.matches(grid,level),"candidate pattern "+name);
        var result=recipe.assemble(grid,level.registryAccess());
        check(result.is(expected)&&result.getCount()==1,"candidate output "+name);
        var alone=CraftingInput.of(1,1,List.of(result));
        check(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,alone,level).isEmpty(),"direct dismantling");
        return result;
    }

    private void build() {
        var anchor=p(0,0,0);
        for (var base:BlockPos.betweenClosed(p(0,-1,-7),p(24,-1,20))) {
            check(level.isEmptyBlock(base),"occupied base "+base);
            level.setBlock(base,Blocks.SMOOTH_STONE.defaultBlockState(),Block.UPDATE_CLIENTS);
        }
        var book=p(2,1,1);
        owner.setPos(Vec3.atBottomCenterOf(p(2,1,-1)));
        owner.setYRot(180+90*turn);
        var stack=candidate("book",Frontier.CORE_ITEM.get(),C,P,C,B,"tfc:rope",B,B,B,B);
        owner.setItemInHand(HAND,stack);
        var hit=new BlockHitResult(Vec3.atCenterOf(book),Direction.UP,book,false);
        check(((BlockItem)stack.getItem()).place(new BlockPlaceContext(owner,HAND,stack,hit)).consumesAction(),"real placement");
        var be=core();
        check(OWNER.equals(be.owner()) && !be.isActivePost(),"preplaced book");
        if (turn==2) {
            LandCommand.found(owner,book,anchor,p(6,0,6));
            checkPostTitle(Territory.State.RESERVED);
        }
        var cells=D0Project.cells(matrix,"I",turn);
        var key=cells.stream().filter(c->c.role().equals("anchor")).findFirst().orElseThrow();
        var built=Map.of(key.pos(),key.source());
        var rules=turn%2==0?D0Project.read("/d0/local.json",Rules.class):Rules.AUTO;
        Map<String,Integer> stock=new HashMap<>();
        for (Cell c:cells) if (!c.role().equals("anchor") && !"upper".equals(c.source().properties().get("half")))
            stock.merge(rules.sources().getOrDefault(c.source().id(),c.source().id()),1,Integer::sum);
        var plan=matrix.preview("B-1",cells,rules,built,stock);
        validate(level,anchor,matrix,plan);
        var nbt=Schematic.export(level,plan,stock).structure();
        check(nbt.getList("blocks",10).size()==169 && !nbt.toString().contains("factoria_core")
                && plan.bill().equals(stock) && stock.values().stream().mapToInt(i->i).sum()==167,"keep export");
        var prior=new HashSet<Pos>();
        prior.add(key.pos());
        for (String stage:List.of("I","II","III")) {
            var changed=new ArrayList<BlockPos>();
            for (Cell c:D0Project.cells(matrix,stage,turn)) {
                if (!prior.add(c.pos())) continue;
                var pos=at(anchor,c.pos());
                check(level.isEmptyBlock(pos),"occupied "+pos);
                var state=c.source();
                var next=state(new State(rules.sources().getOrDefault(state.id(),state.id()),state.properties(),null));
                level.setBlock(pos,next,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                changed.add(pos);
            }
            for (var pos:changed) {
                var old=level.getBlockState(pos);
                Block.updateOrDestroy(old,Block.updateFromNeighbourShapes(old,level,pos),level,pos,Block.UPDATE_ALL);
                level.updateNeighborsAt(pos,old.getBlock());
            }
            check(be==core() && be.refresh() && be.isActivePost(),"post "+turn+" "+stage+" "+be.getBlockState());
            check(be.postLayout().anchor().equals(anchor) && be.postPalette().size()==170,"anchor/palette");
            if (turn==2) {
                checkPostTitle(Territory.State.ACTIVE);
                TerritoryGuard.placement(owner,be.postLayout().cash());
                TerritoryGuard.placement(owner,be.postLayout().stock());
            }
            System.out.println("D1 post "+turn+" "+stage+" total="+prior.size()+" palette="+new TreeSet<>(be.postPalette()));
        }
        if(turn==0) {
            var chest=(Container)level.getBlockEntity(p(1,1,4));
            chest.setItem(0,new ItemStack(Items.STICK,7)); chest.setChanged();
            for(var floor:BlockPos.betweenClosed(p(0,0,-1),p(6,0,-7))) level.setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
            var planner=candidate("planner",Frontier.MARKET_PLANNER.get(),"",P,"",P,"minecraft:stick",P,"",P,"");
            owner.setItemInHand(HAND,planner);
            for (ServerPlayer who:List.of(other,owner)) {
                for(var point:List.of(book,p(0,0,-1),p(6,0,-7))) PlannerService.useOnBlock(level,who,point,false);
                check((who==owner)==(be.marketZone()!=null),"zone authorization "+who.getUUID());
            }
            PlannerService.useOnBlock(level,other,book,true);
            other.setPos(owner.position());
            check(!new FactoriaCoreMenu(1,other.getInventory(),book).clickMenuButton(other,1) && be.marketZone()!=null,"stranger GUI");
            check(!be.canManage(other) && be.canManage(owner),"owner rights");
        }
    }

    private FactoriaCoreBlockEntity core() { return (FactoriaCoreBlockEntity)level.getBlockEntity(p(2,1,1)); }
    private void damage(BlockPos pos,BlockState bad) {
        var before=level.getBlockState(pos);
        level.setBlock(pos,bad,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        check(!core().isActivePost() && !core().refresh() && !core().isFormed(),"unnoticed damage "+pos);
        check(level.getBlockState(pos)==bad,"destructive check");
        level.setBlock(pos,before,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        check(core().refresh() && core().isActivePost(),"repair "+pos);
    }
    private void checkPostTitle(Territory.State state) {
        var title=Territory.get(level).at(p(2,1,1));
        check(title!=null && title.state()==state && title.kind()==Territory.Kind.BUILDING
                && title.owner().equals(OWNER) && title.cells().size()==294
                && title.cells().contains(p(6,5,6)) && title.cells().contains(p(0,0,0)),"post title "+state);
        try {
            TerritoryGuard.placement(owner,p(4,1,4));
            throw new AssertionError("free placement inside post");
        } catch (IllegalArgumentException denied) { check(denied.getMessage().contains("Земля занята"),"wrong refusal"); }
    }
    private void verify() {
        var be=core();
        check(be!=null && be.isActivePost() && OWNER.equals(be.owner()) && be.postLayout().anchor().equals(p(0,0,0)),"verified post "+turn);
        if (turn==2) checkPostTitle(Territory.State.ACTIVE);
        if(turn!=0) return;
        check(be.postPalette().contains(B) && be.postLayout().cash().equals(p(3,1,1)) && be.postLayout().stock().equals(p(1,1,4)),"roles");
        check(((Container)level.getBlockEntity(p(1,1,4))).getItem(0).getCount()==7,"stock");
        var zone=MarketZone.fromCorners(p(0,0,-1),p(6,0,-7),p(2,1,1));
        check(zone.equals(be.marketZone()) && zone.equals(MarketZoneRegistry.get(level).zoneAt(be.getBlockPos())),"saved zone");
    }

    private String trade(boolean restart) throws Exception {
        var be=core();
        if (!restart) {
            var door=p(5,1,5);
            var ds=level.getBlockState(door);
            ((DoorBlock)ds.getBlock()).setOpen(null,level,ds,door,true);
            check(be.refresh() && be.isActivePost(),"open door");
            damage(p(5,2,5),level.getBlockState(p(5,2,5)).setValue(DoorBlock.OPEN,false));
            damage(p(0,1,1),level.getBlockState(p(0,1,1)).setValue(RotatedPillarBlock.AXIS,Direction.Axis.X));
            damage(p(3,5,2),Blocks.AIR.defaultBlockState());
            damage(p(3,2,1),Blocks.STONE.defaultBlockState());
            damage(p(5,1,4),Blocks.STONE.defaultBlockState());
            damage(p(5,1,4),Blocks.IRON_DOOR.defaultBlockState());
            damage(p(2,1,0),Blocks.STONE.defaultBlockState());
            damage(p(3,1,2),Blocks.WATER.defaultBlockState());
            damage(p(0,0,0),Blocks.STONE.defaultBlockState());
            verify();
            long seed=be.getBlockPos().asLong()^OWNER.getMostSignificantBits()^OWNER.getLeastSignificantBits();
            long now=IntegratedEconomyTest.supplierTick(seed,level.getGameTime());
            if(now!=level.getGameTime()) ((ServerLevelData)level.getLevelData()).setGameTime(now);
            StandCalendar.set(level,1000);
            owner.getInventory().clearContent();
            owner.setPos(Vec3.atBottomCenterOf(p(2,1,-1)));
            check(be.turnover()==0 && be.activeNpcs().isEmpty(),"new market");
            check(VisitorLifecycle.manualTrader(other,level,be)==VisitorLifecycle.ManualResult.DENIED,"stranger invite");
            check(VisitorLifecycle.manualTrader(owner,level,be)==VisitorLifecycle.ManualResult.NO_LAND
                    && be.activeNpcs().isEmpty(),"approve the boundary first");
            frontier.LandCommand.found(owner,be.getBlockPos(),p(0,0,-7),p(6,0,6));
            PlannerService.useOnBlock(level,owner,be.getBlockPos(),false);
            owner.setItemInHand(HAND,new ItemStack(Frontier.MARKET_PLANNER.get()));
            owner.setShiftKeyDown(true);
            Frontier.MARKET_PLANNER.get().use(level,owner,HAND);
            owner.setShiftKeyDown(false);
        }
        check(be.activeNpcs().size()==1,"one trader "+be.activeNpcs());
        var guest=be.activeNpcs().getFirst();
        check(guest.stallPos()!=null && level.getBlockState(guest.stallPos()).is(Frontier.MARKET_STALL.get()),"system stall");
        var handle=EasyNpcBridge.find(guest.uuid(),level).handle();
        var merchant=(Merchant)Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC").getMethod("getEasyNPCTradingData").invoke(handle.raw());
        int index=0;
        while(!merchant.getOffers().get(index).getCostA().is(item("tfc:rope").getItem())) index++;
        var offer=merchant.getOffers().get(index);
        if(!restart) {
            check(offer.getCostA().getCount()==4 && offer.getUses()==0,"tier zero rope");
            var menu=new MerchantMenu(17,owner.getInventory(),merchant);
            merchant.setTradingPlayer(owner);
            menu.setSelectionHint(index);
            var fiber=item("tfc:jute_fiber").copyWithCount(4);
            var rope=ItemStack.EMPTY;
            for (int batch=0;batch<2;batch++) {
                var grid=CraftingInput.of(2,2,List.of(fiber.split(1),ItemStack.EMPTY,ItemStack.EMPTY,fiber.split(1)));
                var recipe=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,grid,level).orElseThrow();
                var result=recipe.value().assemble(grid,level.registryAccess());
                check(result.is(offer.getCostA().getItem()) && result.getCount()==2,"jute -> rope");
                if (rope.isEmpty()) rope=result;
                else rope.grow(result.getCount());
            }
            check(fiber.isEmpty() && rope.getCount()==4,"fiber debit");
            menu.getSlot(0).set(rope);
            menu.slotsChanged(menu.getSlot(0).container);
            var output=menu.quickMoveStack(owner,2);
            check(output.is(item("numismatics:bevel").getItem()) && output.getCount()==1 && !menu.getSlot(0).hasItem()
                    && owner.getInventory().countItem(output.getItem())==1,"4 rope -> 8 spur");
            merchant.setTradingPlayer(null);
        }
        check(be.turnover()==1 && offer.getUses()==1 && be.saveCustomOnly(level.registryAccess()).getList("TradeReceipts",10).size()==1,"one real receipt");
        String report="turns=4 stages=3 keep=169/167 stock=7 trader="+guest.uuid()+" rope=4 bevel=1 turnover="+be.turnover()+" uses="+offer.getUses();
        if (restart) {
            var cooldown=be.manualTraderReadyAt();
            damage(p(3,5,2),Blocks.AIR.defaultBlockState());
            verify();
            check(be.turnover()==1 && be.manualTraderReadyAt()==cooldown && cooldown>0,"accounting after damage");
            report+=" repairedAfterTrade=true";
        }
        return report;
    }

    private String run(String step) throws Exception {
        if(step.equals("seed")) {
            StandCalendar.set(level,1000);
            for(int x=(origin.getX()-25)>>4;x<=(origin.getX()+25)>>4;x++)
                for(int z=(origin.getZ()-25)>>4;z<=(origin.getZ()+25)>>4;z++) level.setChunkForced(x,z,true);
            check(!FirstStepsTest.core(level).isActivePost(),"pavilion mistaken for post");
            for(turn=0;turn<4;turn++) build();
            return "candidate=book+planner owner=placement turns=4";
        }
        for(turn=0;turn<4;turn++) verify();
        turn=0;
        return trade(step.equals("restart"));
    }
}
