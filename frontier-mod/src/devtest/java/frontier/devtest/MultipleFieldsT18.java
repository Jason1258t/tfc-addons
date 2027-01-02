package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.FactoriaCoreMenu;
import frontier.FieldWork;
import frontier.LandBook;
import frontier.SettlementRoster;
import frontier.Territory;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable world, two server processes. No seeds, crops, moisture fixtures or harvest credit. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MultipleFieldsT18 {
    private static final String PREFIX="FRONTIER MULTI18 ", WITNESS="FrontierMulti18Test", HOE="tfc:metal/hoe/copper";
    private static final BlockPos SECOND=SOIL.south(3);
    private static final List<BlockPos> A=List.of(SOIL,SOIL.east(),SOIL.east(3),SOIL.east(4));
    private static final List<BlockPos> B=List.of(SECOND,SECOND.east(),SECOND.east(2),SECOND.east(3),SECOND.east(4));
    private static final List<BlockPos> BEDS=java.util.stream.Stream.concat(A.stream(),B.stream()).toList();
    private static NetworkBookF16 book;
    private static String mode,outcome;
    private static int assignedAt;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-multi18-test").requires(src->src.hasPermission(4));
        for (String step:List.of("start","resume")) cmd.then(Commands.literal(step).executes(c->{
            if (mode!=null || ticks!=0) return 0;
            mode=step;
            outcome="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START "+mode),false);
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+outcome+" ticks="+ticks),false);
            return 1;
        })));
    }

    private static void care(List<BlockPos> beds) throws Exception {
        int menu=owner.containerMenu.containerId;
        var a=beds.getFirst();
        var b=beds.getLast();
        var choices=book.page(new LandBook.Request(menu,CARE_LIST,a,a,b,LandBook.NONE,0,0),true);
        var people=choices.getList("Farmers",Tag.TAG_COMPOUND);
        var row=people.getCompound(0);
        require(people.size()==1 && farmer.equals(row.getUUID("Id")) && row.getLong("Work")==FARM.asLong()
                && Arrays.equals(row.getLongArray("Valves"),new long[]{LandBook.DRY_FIELD.asLong()}),"dry option "+choices);
        var quote=new LandBook.Request(menu,CARE_QUOTE,LandBook.DRY_FIELD,a,b,farmer,0,new LandBook.Moisture(0,100).pack());
        var page=book.page(quote,true);
        var approval=LandBook.careApproval(menu,page);
        require(approval!=null && approval.center().equals(LandBook.DRY_FIELD) && !page.contains("Previous")
                && page.getInt("Outside")==0 && page.getInt("Gaps")==5-beds.size()
                && Arrays.equals(page.getLongArray("CareBeds"),beds.stream().mapToLong(BlockPos::asLong).toArray()),
                "wrong care estimate "+page);
        book.page(approval,true);
        book.page(approval,false);
    }

    private static void prepare() throws Exception {
        require(chest(FARM).isEmpty(),"unexpected supplies");
        var soil=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:farmland/mollisol")).orElseThrow();
        for (var p:BEDS) {
            level.setBlock(p.below(),Blocks.STONE.defaultBlockState(),2);
            level.setBlock(p,soil.defaultBlockState(),3);
        }
        care(A);
        care(B);
        assignedAt=ticks;
    }

    private static CompoundTag inspect(BlockPos pos) throws Exception {
        return book.page(new LandBook.Request(owner.containerMenu.containerId,INSPECT,SOIL,pos,pos,LandBook.NONE,0,0),true);
    }

    private static LandBook.Request review(LandBook.Request quote) throws Exception {
        var page=book.page(quote,true);
        var approval=LandBook.plantApproval(quote,page);
        require(approval!=null && page.getInt("Beds")==9 && page.getInt("Fields")==2 && page.getLong("Work")==FARM.asLong()
                && page.getString("Estimate").contains("посев до 36") && FieldWork.planView(level,farmer)==null
                && !chest(FARM).getPersistentData().contains("FrontierFieldOrder"),"wrong planting estimate "+page);
        return approval;
    }

    private static void refused(CompoundTag failure) {
        var error=failure.getString("Error");
        require(error.contains("посев до 8") && error.contains("грядок 9") && FieldWork.planView(level,farmer)==null
                && !chest(FARM).getPersistentData().contains("FrontierFieldOrder"),"capacity refusal "+failure);
    }

    private static UUID issue() throws Exception {
        var quote=LandBook.plantQuote(owner.containerMenu.containerId,SOIL,inspect(SOIL),2);
        require(quote!=null,"missing plant action");
        refused(book.page(quote,false));
        var chest=chest(FARM);
        chest.setItem(2,item(HOE));
        var approval=review(quote);
        var hoe=chest.removeItem(2,1);
        require(ItemStack.matches(hoe,item(HOE)) && chest.isEmpty(),"hoe changed on estimate");
        refused(book.page(approval,false));
        chest.setItem(2,hoe);
        book.page(approval,false);
        quote=LandBook.plantQuote(owner.containerMenu.containerId,SOIL,inspect(B.getLast()),2);
        approval=review(quote);
        var receipt=book.page(approval,true);
        require(LandBook.plantResult(quote,receipt,true) && receipt.getInt("Fields")==2 && receipt.getInt("Beds")==9,
                "invalid receipt "+receipt);
        book.page(approval,false);
        return receipt.getUUID("Order");
    }

    private static UUID checkField(List<BlockPos> beds) throws Exception {
        var land=Territory.get(level);
        var field=land.at(beds.getFirst());
        require(field!=null && field.operator().equals(farmer) && field.cells().size()==3*beds.size(),"parcel "+field);
        UUID instruction=null;
        for (var p:beds) {
            var page=inspect(p);
            var card=page.getCompound("FieldCare");
            if (instruction==null) instruction=card.getUUID("CareOrder");
            require(page.getBoolean("Field") && field.id().equals(page.getUUID("Parcel")) && card.getLong("Pos")==p.asLong()
                    && card.getInt("Beds")==beds.size() && instruction.equals(card.getUUID("CareOrder"))
                    && card.getBoolean("Dry") && !card.contains("Outlet") && !card.contains("Irrigation")
                    && card.getString("Load").contains("грядок 9") && card.getString("Load").contains("посев до 36")
                    && card.getString("Planting").contains("цикл 1 из 2") && level.isEmptyBlock(p.above()),
                    "wrong card "+p+" "+card);
        }
        return instruction;
    }

    private static CompoundTag verify() throws Exception {
        var plan=FieldWork.planView(level,farmer);
        var chest=chest(FARM);
        require(plan!=null && plan.cycles()==2 && !plan.done() && plan.completed()==0 && plan.plots().size()==9
                && plan.plots().stream().map(FieldWork.View::soil).collect(Collectors.toSet()).equals(Set.copyOf(BEDS))
                && plan.plots().stream().allMatch(v->plan.order().equals(v.order()) && v.food()==0 && !v.phase().equals("HELD"))
                && plan.order().equals(chest.getPersistentData().getUUID("FrontierFieldOrder"))
                && ItemStack.matches(chest.getItem(2),item(HOE)),"wrong plan, stamp or tool "+plan);
        var land=Territory.get(level);
        var a=checkField(A);
        var b=checkField(B);
        require(!a.equals(b) && !land.at(SOIL).id().equals(land.at(SECOND).id())
                && land.at(SOIL.east(2))==null && land.at(SOIL.south())==null,"merged fields or captured path");
        var ids=new CompoundTag();
        ids.putUUID("Farmer",farmer);
        ids.putUUID("Order",plan.order());
        ids.putUUID("CareA",a);
        ids.putUUID("CareB",b);
        ids.putUUID("FieldA",land.at(SOIL).id());
        ids.putUUID("FieldB",land.at(SECOND).id());
        return ids;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(outcome)) return;
        level=event.getServer().overworld();
        boolean fresh=mode.equals("start");
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,SOIL);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90) {
                if (fresh) {
                    require(SettlementRoster.get(level).towns().isEmpty(),"fresh world required");
                    SupplyTest.start();
                } else {
                    StandCalendar.set(level,1200);
                    owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
                    near(FARM);
                    level.players().add(owner);
                    farmer=Territory.get(level).at(SOIL).operator();
                }
                owner.containerMenu=new FactoriaCoreMenu(51,owner.getInventory(),CORE);
                require(owner.containerMenu.stillValid(owner),"book range");
            }
            require(ticks<360,"immigration or reload timeout");
            if (context().town().independent(farmer)==null || level.getEntity(farmer)==null) return;
            if (fresh && assignedAt==0) prepare();
            // Earthworks reviews one site every 20 ticks. Let both become ready.
            if (fresh && ticks-assignedAt<45) return;
            var order=fresh?issue():null;
            var ids=verify();
            // Independent witness on the test treasury. Never restore or patch the farm from it.
            var treasury=chest(CITY);
            if (fresh) {
                require(order.equals(ids.getUUID("Order")),"receipt disagrees with ledger");
                treasury.getPersistentData().put(WITNESS,ids);
                treasury.setChanged();
            } else require(ids.equals(treasury.getPersistentData().getCompound(WITNESS)),"changed IDs after restart "+ids);
            outcome="PASS "+mode+" fields=2 beds=4+5 dry=true completed=0 order="+ids.getUUID("Order")
                    +(fresh?" bare=blocked swapped=blocked replay=blocked":" ids=unchanged");
        } catch (Throwable ex) {
            outcome="ASSERTFAIL "+mode+" "+ex;
            ex.printStackTrace();
        }
        if (book!=null) book.close();
        if (owner!=null) level.players().remove(owner);
        System.out.println(PREFIX+outcome+" ticks="+ticks);
    }
}
