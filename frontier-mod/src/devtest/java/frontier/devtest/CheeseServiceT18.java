package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.LandBook;
import frontier.ResidentRoutinePolicy;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** The maker placed this wheel through the book. Clock and random ticks are accelerated.
 * Manual mode also removes the remaining quarters to simulate an external loss without loot. */
final class CheeseServiceT18 {
    private static final String LOG="FRONTIER CHEESEWORKER18 service ", WITNESS="FrontierService18Test";
    private static final long AGED=29L*24000;
    private static final int KNIFE=7, STOCK=8, PERSONAL=12, END=16;
    private static final String GOUDA="firmalife:food/gouda";
    private final NetworkBookF16 book;
    private final int menu;
    private final BlockPos work,wheel,storage;
    private final Object clock;
    private final Class<?> food;
    private final ItemStack blade=item("tfc:stone/knife/igneous_extrusive");
    private final CompoundTag portions=new CompoundTag();
    private UUID batch;
    private int due,left=4,served;
    private boolean away;
    private long cutDate=-1;
    private Tag withdrawn;
    private enum Step { AGE, ZERO, PRIVATE, RESERVE, FULL, RESUMED, REFILL, EMPTY, MANUAL, BLOCKED, CLEARED }
    private FakePlayer visitor;
    private Tag slice;
    private LandBook.Request staleClear;
    private Step state;

    CheeseServiceT18(NetworkBookF16 book,int menu,BlockPos work,BlockPos wheel,Object clock) throws Exception {
        this.book=book;
        this.menu=menu;
        this.work=work;
        this.wheel=wheel;
        storage=work.west(4);
        this.clock=clock;
        food=Class.forName("net.dries007.tfc.common.component.food.FoodCapability");
    }

    private LandBook.Request request(LandBook.Action action,int choice,long nonce) {
        return new LandBook.Request(menu,action,CORE,work,work,action==CHEESE_LIST?LandBook.NONE:worker,nonce,choice);
    }

    private CompoundTag page(LandBook.Request request) throws Exception {
        var p=book.page(request,true);
        require(p.getBoolean("Service") && p.getLong("Work")==work.asLong() && worker.equals(p.getUUID("Worker"))
                && !p.getString("Status").isBlank() && p.contains("Counters",Tag.TAG_LIST),"service page "+p);
        for (String key:new String[]{"Goal","Stock","Kitchen","Personal","Remaining"})
            require(p.contains(key,Tag.TAG_INT) && p.getInt(key)>=0 && p.getInt(key)<=4,"service field "+key+" "+p);
        require(p.getInt("Kitchen")==0 && !p.contains("Store") && !p.contains("Seal"),"unrequested kitchen "+p);
        if (request.action()!=CHEESE_LIST) require(p.getInt("Choice")==request.choice()
                && p.getLong("Destination")==work.asLong(),"wrong terms "+p);
        return p;
    }

    private void totals(int goal,int stock,int personal) throws Exception {
        var p=page(request(CHEESE_LIST,3,0));
        require(p.getInt("Goal")==goal && p.getInt("Stock")==stock && p.getInt("Personal")==personal
                && p.getInt("Remaining")==left,"wrong service balances "+p);
        System.out.println(LOG+"tick="+ticks+" "+p);
    }

    private LandBook.Request quote(int choice) throws Exception {
        var p=page(request(CHEESE_QUOTE,choice,0));
        require(!p.getString("Estimate").isBlank() && p.getLong("Signature")!=0,"estimate "+p);
        return request(CHEESE_ASSIGN,choice,p.getLong("Signature"));
    }

    private void sign(int choice) throws Exception {
        var signed=quote(choice);
        var p=page(signed);
        require(p.getLong("Confirmed")==signed.revision(),"wrong signature "+p);
        book.page(signed,false);
    }

    private long elapsed() throws Exception {
        var entity=level.getBlockEntity(wheel);
        return (long)entity.getClass().getMethod("getTicksSinceUpdate").invoke(entity);
    }

    // ServerCalendar adds delta / rate to player time. Keep dayTime within the paid shift.
    private void accelerate(long target) throws Exception {
        long before=elapsed(),day=level.getDayTime();
        require(target>before,"missed threshold "+before);
        for (int factor:new int[]{8192,128,1}) {
            long delta=(target-elapsed())/factor;
            if (delta==0) continue;
            clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,1f/factor);
            clock.getClass().getMethod("skipForwardBy",long.class).invoke(clock,delta);
        }
        clock.getClass().getMethod("setCalendarTickRate",float.class).invoke(clock,0f);
        require(elapsed()==target && ResidentRoutinePolicy.get().phase(day).equals(ResidentRoutinePolicy.get().phase(level.getDayTime())),
                "aging time "+elapsed()+" day="+level.getDayTime());
        System.out.println(LOG+"accelerated=true elapsed="+before+" -> "+target+" day="+day+" -> "+level.getDayTime());
    }

    private int quarters(String age) {
        var block=level.getBlockState(wheel);
        var be=level.getBlockEntity(wheel);
        if (block.isAir() && be==null) return 0;
        var props=block.getBlock().getStateDefinition();
        require(be!=null && BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString().equals("firmalife:gouda_wheel")
                && batch.equals(be.components().getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY)
                    .copyTag().getUUID("FrontierCellarOrder"))
                && age.equalsIgnoreCase(block.getValue(props.getProperty("age")).toString())
                && Boolean.FALSE.equals(block.getValue(props.getProperty("rack"))),"wrong wheel "+block);
        int n=(Integer)block.getValue(props.getProperty("count"));
        require(n>=1 && n<=4 && (n==4 || !block.isRandomlyTicking()),"quarters "+block);
        return n;
    }

    void begin(UUID cellarOrder) throws Exception {
        batch=cellarOrder;
        require(level.isEmptyBlock(storage) && level.setBlockAndUpdate(storage,Blocks.CHEST.defaultBlockState()),
                "withdrawal chest");
        require(chest(work).getItem(KNIFE).isEmpty() && level.getRecipeManager().byKey(
                ResourceLocation.parse("tfc:crafting/stone/knife/igneous_extrusive")).isPresent(),"knife fixture");
        chest(work).setItem(KNIFE,blade.copy());
        require(quarters("fresh")==4,"fresh wheel");
        accelerate(AGED-256);
        state=Step.AGE;
        due=ticks+120;
    }

    private void mature() throws Exception {
        accelerate(AGED-1);
        var block=level.getBlockState(wheel);
        require(block.isRandomlyTicking() && Boolean.TRUE.equals(block.getValue(block.getBlock().getStateDefinition()
                .getProperty("aging"))),"aging stopped "+block);
        block.randomTick(level,wheel,level.random);
        require(quarters("fresh")==4 && elapsed()==AGED-1,"aged early");
        accelerate(AGED);
        level.getBlockState(wheel).randomTick(level,wheel,level.random);
        require(quarters("aged")==4 && elapsed()==0,"did not mature");
        totals(0,0,0);
        state=Step.ZERO;
        due=ticks+220;
    }

    private void personal() throws Exception {
        totals(0,0,0);
        var changed=quote(21);
        book.page(request(CHEESE_ASSIGN,22,changed.revision()),false);
        book.page(changed,false);
        var switched=quote(21);
        book.page(request(CHEESE_ASSIGN,11,switched.revision()),false);
        book.page(switched,false);
        totals(0,0,0);
        sign(21);
        totals(0,0,1);
        state=Step.PRIVATE;
    }

    private Tag image(ItemStack slice) throws Exception {
        require(slice.is(item(GOUDA).getItem()) && slice.getCount()==1,"portion "+slice);
        var tag=(CompoundTag)KitchenPurchaseT18.image(slice);
        var data=tag.getCompound("components").getCompound("tfc:food");
        var traits=data.getList("traits",Tag.TAG_STRING);
        require(traits.size()==1 && traits.getString(0).equals("firmalife:aged")
                && data.contains("creation_date",Tag.TAG_LONG) && data.getLong("creation_date")>=0
                && !(boolean)food.getMethod("isRotten",ItemStack.class).invoke(null,slice.copy()),"quality "+tag);
        return tag;
    }

    // Compare the entire original payload across trips and restart. A new serving must bear
    // the rounded date read from TFC on the tick the physical wheel lost its quarter.
    private void shelves(int count) throws Exception {
        var box=chest(work);
        require(box.countItem(blade.getItem())==(away?0:1) && box.getItem(3).isEmpty()
                && box.getItem(2).getCount()==1 && box.getItem(2).is(item("firmalife:food/milk_curd").getItem()),
                "duplicate tool or changed leftovers");
        int n=0,personal=0;
        for (int i=STOCK;i<END;i++) {
            var stack=box.getItem(i);
            String key="Slot"+i;
            if (stack.isEmpty()) {require(!portions.contains(key),"lost slice "+i);continue;}
            var tag=image(stack);
            if (!portions.contains(key)) {
                long date=((CompoundTag)tag).getCompound("components").getCompound("tfc:food").getLong("creation_date");
                require(cutDate>=0 && date==cutDate,"wrong cut date "+cutDate+" "+tag);
                portions.put(key,tag);
                cutDate=-1;
            }
            require(tag.equals(portions.get(key)),"changed serving "+key+" "+tag);
            if (i>=PERSONAL) personal++;
            n++;
        }
        require(n==count && personal==(count==0?0:1) && portions.size()==n && box.countItem(item(GOUDA).getItem())==n,
                "shelves count="+n+" private="+personal+" expected="+count);
        var store=chest(storage);
        require(withdrawn==null?store.isEmpty():store.countItem(item(GOUDA).getItem())==1
                && withdrawn.equals(image(store.getItem(0))),"withdrawal changed");
    }

    private void observe(Vec3 npc) throws Exception {
        var knife=chest(work).getItem(KNIFE);
        if (knife.isEmpty() && !away) {
            require((state==Step.PRIVATE || state==Step.RESERVE || state==Step.REFILL)
                    && npc.distanceToSqr(Vec3.atCenterOf(work))<=9 && cutDate<0,"unexpected knife pickup "+state+" "+npc);
            System.out.println(LOG+"knife pickup="+state+" worker="+npc+" tick="+ticks);
            away=true;
        }
        int count=quarters("aged");
        if (count!=left) {
            require(away && knife.isEmpty() && cutDate<0 && count==left-1
                    && npc.distanceToSqr(Vec3.atBottomCenterOf(wheel))<=9,"remote or repeated cut "+count+" "+npc);
            cutDate=(long)food.getMethod("getRoundedCreationDate").invoke(null);
            left=count;
            System.out.println(LOG+"cut remaining="+left+" rounded="+cutDate+" worker="+npc);
        }
        if (!knife.isEmpty()) {
            require(ItemStack.matches(blade,knife),"changed knife "+knife);
            if (away) {
                require(cutDate>=0 && npc.distanceToSqr(Vec3.atCenterOf(work))<=9,"knife without a cut "+npc);
                served++;
                away=false;
                shelves(served);
                require(cutDate<0,"knife returned without portion");
            }
        }
        if (ticks%20==0) shelves(served);
    }

    private void save() throws Exception {
        totals(2,2,0);
        shelves(3);
        var witness=new CompoundTag();
        witness.putUUID("Worker",worker);
        witness.putUUID("Batch",batch);
        witness.put("Portions",portions.copy());
        witness.put("Knife",blade.save(level.registryAccess()));
        chest(storage).getPersistentData().put(WITNESS,witness);
        chest(storage).setChanged();
    }

    void restore() throws Exception {
        var witness=chest(storage).getPersistentData().getCompound(WITNESS);
        worker=witness.getUUID("Worker");
        batch=witness.getUUID("Batch");
        portions.merge(witness.getCompound("Portions"));
        served=3;
        left=1;
        require(quarters("aged")==1 && level.getEntity(worker)!=null && chest(storage).isEmpty()
                && witness.get("Knife").equals(chest(work).getItem(KNIFE).save(level.registryAccess())),"resume "+witness);
        require(portions.size()==3,"receipt "+portions);
        shelves(3);
        totals(2,2,0);
        state=Step.RESUMED;
        due=ticks+120;
    }

    private void withdraw() throws Exception {
        totals(2,2,0);
        int slot=STOCK;
        while (slot<PERSONAL && chest(work).getItem(slot).isEmpty()) slot++;
        require(slot<PERSONAL && chest(storage).isEmpty(),"missing reserve");
        withdrawn=portions.get("Slot"+slot);
        chest(storage).setItem(0,chest(work).removeItem(slot,1));
        portions.remove("Slot"+slot);
        served--;
        shelves(2);
        totals(2,1,0);
        state=Step.REFILL;
    }

    private CompoundTag cellar() throws Exception {
        var p=book.page(request(CHEESE_LIST,2,0),true);
        require(p.getBoolean("Cellar") && worker.equals(p.getUUID("Worker")) && p.getLong("Work")==work.asLong(),
                "unexpected cellar "+p);
        return p;
    }

    private void balance(boolean lost) throws Exception {
        var p=cellar();
        require(batch.equals(p.getUUID("Order")) && p.getLong("Floor")==wheel.below().asLong()
                && p.getInt("Remaining")==3 && p.getBoolean("Lost")==lost,"bad manual balance "+p);
        totals(0,0,0);
    }

    private LandBook.Request clear(LandBook.Action action,BlockPos floor,long revision) {
        return new LandBook.Request(menu,action,CORE,work,floor,worker,revision,4);
    }

    private LandBook.Request clearQuote() throws Exception {
        var p=book.page(clear(CHEESE_QUOTE,wheel.below(),0),true);
        require(p.getLong("Signature")!=0,"missing loss signature "+p);
        return clear(CHEESE_ASSIGN,wheel.below(),p.getLong("Signature"));
    }

    private Tag visitorSlice() throws Exception {
        var bag=visitor.getInventory();
        var cheese=item(GOUDA).getItem();
        require(bag.countItem(cheese)==1 && ItemStack.matches(visitor.getMainHandItem(),blade)
                && owner.getInventory().countItem(cheese)==0,"missing or duplicate manual slice");
        for (int i=0;i<bag.getContainerSize();i++) if (bag.getItem(i).is(cheese)) return image(bag.getItem(i));
        throw new AssertionError("manual slice disappeared");
    }

    private void cutByHand() throws Exception {
        totals(0,0,0);
        visitor=new FakePlayer(level,new GameProfile(new UUID(18,696001),"CellarVisitor"));
        visitor.setPos(Vec3.atBottomCenterOf(wheel.south()));
        require(visitor.getInventory().isEmpty() && !visitor.getAbilities().instabuild && level.noCollision(visitor),
                "manual player fixture");
        visitor.setItemInHand(InteractionHand.MAIN_HAND,blade.copy());
        var hit=level.clip(new ClipContext(visitor.getEyePosition(),Vec3.atLowerCornerOf(wheel).add(.6875,.4,.6875),
                ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,visitor));
        var original=level.getBlockEntity(wheel);
        long date=(long)food.getMethod("getRoundedCreationDate").invoke(null);
        require(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(wheel)
                && visitor.gameMode.useItemOn(visitor,level,visitor.getMainHandItem(),InteractionHand.MAIN_HAND,hit).consumesAction()
                && original==level.getBlockEntity(wheel) && quarters("aged")==3,"manual cut "+hit);
        slice=visitorSlice();
        require(((CompoundTag)slice).getCompound("components").getCompound("tfc:food").getLong("creation_date")==date,
                "wrong manual date "+slice);
        left=3;
        balance(false); // The first refresh of the cellar page observes the external cut.
        book.page(clear(CHEESE_QUOTE,wheel.below(),0),false);
        state=Step.MANUAL;
        due=ticks+100;
    }

    private String manualStep() throws Exception {
        require(slice.equals(visitorSlice()) && ItemStack.matches(chest(work).getItem(KNIFE),blade),
                "manual slice or worker knife changed");
        if (ticks<due) return "RUNNING";
        shelves(0);
        switch (state) {
            case MANUAL -> {
                require(quarters("aged")==3,"duplicate cut");
                balance(false);
                // Simulate a lost wheel, avoiding separate break loot from Firmalife's loot table.
                require(level.removeBlock(wheel,false) && level.isEmptyBlock(wheel)
                        && level.getBlockEntity(wheel)==null,"lost wheel fixture");
                balance(true);
                var wrong=clearQuote();
                book.page(clear(CHEESE_ASSIGN,wheel.below().east(),wrong.revision()),false);
                book.page(wrong,false);
                balance(true);
                staleClear=clearQuote();
                require(level.setBlockAndUpdate(wheel,Blocks.STONE.defaultBlockState()),"occupy former wheel");
                state=Step.BLOCKED;
                due=ticks+40;
            }
            case BLOCKED -> {
                book.page(staleClear,false);
                book.page(clear(CHEESE_QUOTE,wheel.below(),0),false);
                require(level.getBlockState(wheel).is(Blocks.STONE) && level.removeBlock(wheel,false)
                        && level.isEmptyBlock(wheel),"substitute was changed");
                book.page(staleClear,false);
                balance(true);
                var accepted=clearQuote();
                var result=book.page(accepted,true);
                require(result.getBoolean("Cleared") && result.getLong("Confirmed")==accepted.revision(),
                        "missing clearance receipt "+result);
                book.page(accepted,false);
                left=0;
                state=Step.CLEARED;
                due=ticks+120;
            }
            case CLEARED -> {
                var p=cellar();
                require(!p.contains("Order") && !p.getBoolean("Lost") && !p.contains("Floor")
                        && level.isEmptyBlock(wheel) && level.getBlockEntity(wheel)==null,"stale cellar "+p);
                book.page(clear(CHEESE_QUOTE,wheel.below(),0),false);
                totals(0,0,0);
                return "PASS manual=1 remaining=3 credited=0 lost=true stale=blocked cleared=true replay=blocked accelerated=true";
            }
            default -> throw new AssertionError(state);
        }
        return "RUNNING";
    }

    String step(Vec3 npc,boolean manual) throws Exception {
        if (state==Step.MANUAL || state==Step.BLOCKED || state==Step.CLEARED) return manualStep();
        if (state==Step.AGE) {
            require(quarters("fresh")==4 && ItemStack.matches(chest(work).getItem(KNIFE),blade),"cut before maturity");
            if (ticks>=due) mature();
            return "RUNNING";
        }
        observe(npc);
        if (ticks%200==0) System.out.println(LOG+state+" "+npc+" "+page(request(CHEESE_LIST,3,0)));
        switch (state) {
            case ZERO -> {
                if (ticks>=due) {
                    if (manual) cutByHand();
                    else personal();
                }
            }
            case PRIVATE -> {
                if (served==1) {
                    totals(0,0,0);
                    sign(12);
                    totals(2,0,0);
                    state=Step.RESERVE;
                }
            }
            case RESERVE -> {
                if (served==3) {
                    totals(2,2,0);
                    state=Step.FULL;
                    due=ticks+220;
                }
            }
            case FULL -> {
                if (ticks>=due) {
                    require(left==1 && !away,"reserve overshoot");
                    save();
                    return "PASS service=stock aged=696000 default=0 personal=1 goal=2 stock=2 remaining=1 replay=blocked accelerated=true";
                }
            }
            case RESUMED -> {if (ticks>=due) withdraw();}
            case REFILL -> {
                if (served==3) {
                    totals(2,2,0);
                    state=Step.EMPTY;
                    due=ticks+220;
                }
            }
            case EMPTY -> {
                if (ticks>=due) {
                    require(left==0 && !away && withdrawn!=null,"missing fourth serving");
                    totals(2,2,0);
                    shelves(3);
                    return "PASS service=refill restored=true personal=1 goal=2 stock=2 withdrawn=1 remaining=0 dated=true knife=returned";
                }
            }
            default -> throw new AssertionError(state);
        }
        return "RUNNING";
    }
}
