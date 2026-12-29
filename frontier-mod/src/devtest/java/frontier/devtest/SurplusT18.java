package frontier.devtest;

import frontier.Earthworks;
import frontier.FactoriaCoreMenu;
import frontier.FarmMarket;
import frontier.FieldLayout;
import frontier.FieldWork;
import frontier.FreeFarmCounter;
import frontier.LandBook;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable post, fixed TFC clock, one seed. Advance maturity on the planted block only.
 * Count and fingerprint actual drops before pickup, then reconcile the private shelf and F2. */
@EventBusSubscriber(modid="frontier_devtest")
public final class SurplusT18 {
    private static final String PREFIX="FRONTIER SURPLUS18 ";
    private static final int MENU=61;
    private static String result;
    private static NetworkBookF16 book;
    private static int prepared,harvest;
    private static UUID order;
    private static CompoundTag unit;
    private static long date;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-surplus18-test").requires(src->src.hasPermission(4));
        cmd.then(Commands.literal("start").executes(c->{
            if (result!=null || ticks!=0) return 0;
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(PREFIX+"START"),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS")?1:0;
        })));
    }

    private static void prepare() throws Exception {
        plot(SOIL);
        near(FARM);
        owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
        require(chest(FARM).isEmpty() && FarmMarket.view(level,farmer)==null,"unexpected stock");
        chest(FARM).setItem(1,item(SEED));
        var p=FieldLayout.place(FieldLayout.code(FieldLayout.Design.BED,0,true),SOIL.north());
        var quote=book.page(new LandBook.Request(MENU,CARE_QUOTE,p.valve(),p.first(),p.last(),farmer,0,
                FieldLayout.pack(p.code(),new LandBook.Moisture(0,100).pack())),true);
        require(p.matches(quote.getLongArray("CareBeds")),"wrong bed "+quote);
        book.page(LandBook.careApproval(MENU,quote),true);
        prepared=ticks;
    }

    private static void assign() throws Exception {
        require(Earthworks.status(owner,CORE,farmer,false).contains("Готово"),"unprepared care");
        var page=book.page(new LandBook.Request(MENU,INSPECT,SOIL,SOIL,SOIL,LandBook.NONE,0,0),true);
        var home=LandBook.plantQuote(MENU,SOIL,page,1,false,false);
        var trade=LandBook.plantQuote(MENU,SOIL,page,1,false,true);
        var preview=book.page(home,true);
        var sign=LandBook.plantApproval(home,preview);
        require(sign!=null && LandBook.plantApproval(trade,preview)==null,"changed consent "+preview);
        book.page(new LandBook.Request(MENU,PLANT_ASSIGN,sign.center(),sign.first(),sign.last(),
                sign.id(),sign.revision(),trade.choice()),false);
        book.page(sign,false);
        var chest=chest(FARM);
        require(FieldWork.planView(level,farmer)==null && !chest.getPersistentData().contains("FrontierFieldOrder")
                && ItemStack.matches(chest.getItem(1),item(SEED)) && chest.getItem(0).isEmpty(),"forged order");
        preview=book.page(trade,true);
        sign=LandBook.plantApproval(trade,preview);
        require(sign!=null && preview.getBoolean("Surplus") && preview.getInt("Beds")==1
                && LandBook.plantApproval(home,preview)==null,"missing consent "+preview);
        var receipt=book.page(sign,true);
        require(LandBook.plantResult(trade,receipt,true) && receipt.getInt("Beds")==1,"receipt "+receipt);
        order=receipt.getUUID("Order");
        book.page(sign,false);
        require(chest.getPersistentData().getString("FrontierFieldStep").equals("S/SCOUT")
                && ItemStack.matches(chest.getItem(1),item(SEED)),"initial stamp or seed changed");
        System.out.println(PREFIX+"approved "+receipt.getString("Estimate"));
    }

    private static CompoundTag image(ItemStack stack) {
        return (CompoundTag)stack.copyWithCount(1).save(level.registryAccess());
    }

    private static void drops() {
        int seeds=0;
        for (var drop:level.getEntitiesOfClass(ItemEntity.class,new AABB(SOIL).inflate(4))) {
            var stack=drop.getItem();
            if (stack.is(item(SEED).getItem())) seeds+=stack.getCount();
            if (!stack.is(item(FOOD).getItem())) continue;
            if (unit==null) unit=image(stack);
            require(unit.equals(image(stack)),"mixed drops");
            harvest+=stack.getCount();
        }
        require(seeds==1 && harvest>2,"drops seeds="+seeds+" harvest="+harvest);
        var food=unit.getCompound("components").getCompound("tfc:food");
        date=food.getLong("creation_date");
        require(food.contains("creation_date",Tag.TAG_LONG) && date>=0,"missing TFC date "+unit);
        System.out.println(PREFIX+"drops seeds="+seeds+" harvest="+harvest+" unit="+unit);
    }

    private static void finish(FieldWork.View view) {
        var market=FarmMarket.view(level,farmer);
        if (market==null || market.lot()==null) return;
        var offer=FreeFarmCounter.offer(owner,farmer);
        int stock=Math.min(6,harvest-2);
        require(view.food()==harvest && view.seeds()==1 && market.rateBps()==1000 && market.free()==stock
                && market.stock().getCount()==stock && unit.equals(image(market.stock()))
                && offer.lot().equals(market.lot()) && offer.available()==stock && offer.price()==3
                && unit.equals(image(offer.item())),"wrong F2 offer "+offer+" "+market);
        var chest=chest(FARM);
        require(chest.getItem(0).isEmpty() && ItemStack.matches(chest.getItem(1),item(SEED))
                && chest.countItem(item(SEED).getItem())==1 && level.isEmptyBlock(SOIL.above()),"seed or shelf");
        int kept=0;
        for (int i=2;i<chest.getContainerSize();i++) {
            var stack=chest.getItem(i);
            if (stack.isEmpty()) continue;
            require(unit.equals(image(stack)),"private batch mismatch "+stack);
            kept+=stack.getCount();
        }
        require(kept>=2 && kept+stock==harvest,"balance harvest="+harvest+" kept="+kept+" stock="+stock);
        result="PASS changed=blocked replay=blocked crops=1 seeds=1 reserve=2 price=3 harvest="+harvest
                +" kept="+kept+" stock="+stock+" date="+date;
    }

    private static void watch() throws Exception {
        var view=FieldWork.view(level,farmer);
        require(view!=null && order.equals(view.order()) && view.soil().equals(SOIL) && !view.phase().equals("HELD"),
                "field "+view);
        if (!last.equals(view.phase()) || ticks%240==0) System.out.println(PREFIX+view+" ticks="+ticks);
        if (!last.equals(view.phase())) {
            last=view.phase();
            switch (last) {
                case "GROW" -> {
                    require(chest(FARM).isEmpty() && view.crop().equals("cabbage"),"seed not consumed "+view);
                    mature(SOIL.above());
                }
                case "PICKUP" -> drops();
                case "RETURN" -> require(harvest>2 && view.food()==harvest && view.seeds()==1
                        && chest(FARM).isEmpty(),"pickup mismatch "+view);
            }
        }
        if (last.equals("DONE")) finish(view);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,SOIL);
                book.force();
            }
            if (ticks<90) return;
            if (ticks>=3200) throw new AssertionError("timeout "+FieldWork.planView(level,farmer));
            if (ticks==90) start();
            if (context().town().independent(farmer)==null) return;
            if (prepared==0) prepare();
            if (ticks-prepared<40) return;
            if (order==null) assign();
            watch();
            if ("RUNNING".equals(result)) return;
        } catch (Throwable ex) {
            result="ASSERTFAIL ticks="+ticks+" "+ex;
            ex.printStackTrace();
        }
        if (owner!=null) level.players().remove(owner);
        if (book!=null) book.close();
        System.out.println(PREFIX+result+" ticks="+ticks);
    }
}
