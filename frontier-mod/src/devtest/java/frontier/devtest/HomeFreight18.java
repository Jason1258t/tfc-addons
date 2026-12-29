package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.CourierJob.Phase.*;
import static frontier.HomeRequest.Action.*;
import static frontier.devtest.Home18.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable overworld. Start carry once, then run receive, cancel and loss on separate copies after a clean stop. */
@EventBusSubscriber(modid="frontier_devtest")
public final class HomeFreight18 {
    private static final String LOG="FRONTIER HOME18 FREIGHT ", WITNESS="FrontierFreight18Witness";
    private static final BlockPos SITE=BASE.offset(26,0,4), BIN=SITE.offset(1,0,3), WORK=BASE.offset(12,0,3),
            PILLOW=BASE.offset(7,0,2), TILL=BASE.offset(2,0,4), RECORD=BASE.offset(2,0,6);
    private static final HomePlan PLAN=new HomePlan(BASE.offset(15,0,3),Direction.NORTH,"oak",true);
    private static final String PANE="minecraft:glass_pane", HAMMER="tfc:metal/hammer/copper";
    private static final int MENU=81, SLOT=5;
    private static String mode,result="IDLE";
    private static int clock,stage,since,steps;
    private static UUID canopy,builder,job,keeper,id,trip,successor;
    private static NetworkBookF16 ledger;
    private static HomeRequest signed,stale;
    private static Vec3 last;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-home18-freight").requires(s->s.hasPermission(4));
        for (String step:new String[]{"carry","receive","cancel","loss"}) cmd.then(Commands.literal(step).executes(c->{
            if (!result.equals("IDLE")) return 0;
            level=c.getSource().getServer().overworld();
            mode=step;
            result="RUNNING";
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" tick="+clock+" stage="+stage),true);
            return 1;
        })));
    }

    private static HomeRequest house(int index) {
        return new HomeRequest(MENU,HomeRequest.View.PANES,PLAN.corner(),PLAN.end(),0,0,index,REVIEW,0);
    }

    private static void staff(BlockPos work,HomeRequest.Action... actions) {
        var q=new HomeRequest(MENU,HomeRequest.View.STAFF,work,PILLOW,0,0,0,REVIEW,0);
        for (var action:actions) accept(offer(q,action));
    }

    private static CompoundTag land(LandBook.Action action,BlockPos pos,UUID booking,long token) throws Exception {
        return ledger.page(new LandBook.Request(MENU,action,SITE,pos,pos,booking,token,0),true);
    }

    private static void permit(LandBook.Action action) throws Exception {
        var card=land(LandBook.Action.PLAN,SITE,LandBook.NONE,0).getCompound("Warehouse");
        land(action,SITE,canopy,card.getLong("Signature"));
    }

    private static void placeBed() {
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(PILLOW,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(PILLOW.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
    }

    private static void seed() throws Exception {
        StandCalendar.set(level,2000);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-2,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        for (var p:new BlockPos[]{TILL,WORK,RECORD}) level.setBlock(p,Blocks.CHEST.defaultBlockState(),3);
        staff(TILL,TREASURY);
        sell(true,false);
        var poured=HomeGlassTrade.buy(TILL);
        var start=BASE.offset(24,0,2);
        owner.setPos(Vec3.atBottomCenterOf(start.east().north()));
        var panes=HomeGlassProbe.cut(owner,start,poured);
        near(CORE);
        owner.getInventory().setItem(15,panes);
        placeBed();
        staff(PILLOW,HomeRequest.Action.BED);
        staff(WORK,OPEN,INVITE,HIRE,ADVANCE);
        builder=byWork(WORK);
        job=context().town().resident(builder).vacancy();
        require(chest(TILL).isEmpty(),"builder advance did not use sales proceeds");
        // Separate three stacks cover the keeper, the next hire and the remaining physical reserve.
        for (int i=0;i<3;i++) chest(TILL).setItem(i,item(SPUR).copyWithCount(64));
        ledger=new NetworkBookF16(level,SITE);
        owner.setItemInHand(InteractionHand.OFF_HAND,item("tfc:wood/log/maple"));
        land(LandBook.Action.BOOK,SITE,LandBook.NONE,0);
        canopy=Territory.get(level).at(SITE).id();
        permit(LandBook.Action.PERMIT_CANOPY);
        WarehouseInspectionProbe.build(owner,CORE,canopy,"maple");
    }

    // Do not call the inspector on the same tick as spawn and hire. Wait for the worker
    // to physically reach the work chest, then observe the outstanding visit until accepted.
    private static boolean dispatched;
    private static boolean inspected() throws Exception {
        var mob=level.getEntity(builder);
        require(mob!=null && mob.isAlive(),"inspector unavailable");
        if (!dispatched) {
            var routine=ResidentRoutineData.get(level).observation(builder);
            if (routine==null || routine.phase().activity()!=ResidentRoutinePolicy.Activity.WORK
                    || routine.state()!=ResidentRoutinePolicy.State.ARRIVED || !mob.onGround()
                    || mob.distanceToSqr(Vec3.atCenterOf(WORK))>6.25) return false;
            permit(LandBook.Action.ACCEPT_CANOPY);
            require(Territory.get(level).at(SITE).state()==Territory.State.RESERVED,"instant inspection");
            dispatched=true;
            System.out.println(LOG+"called inspector="+builder+" from="+mob.position()+" tick="+clock);
        }
        if (Territory.get(level).at(SITE).state()==Territory.State.ACTIVE) return true;
        if (clock%20==0) {
            var state=Territory.get(level).save(new CompoundTag(),level.registryAccess());
            var calls=state.getList("Inspections",Tag.TAG_COMPOUND);
            require(calls.size()==1 && builder.equals(calls.getCompound(0).getUUID("Worker"))
                    && canopy.equals(calls.getCompound(0).getUUID("Booking")),"lost inspection at "+mob.position());
            if (clock%100==0) System.out.println(LOG+"inspecting at "+mob.position());
        }
        return false;
    }

    private static void connect() throws Exception {
        var supply=land(LandBook.Action.INSPECT,SITE.above(3),LandBook.NONE,0).getCompound("Supply");
        land(LandBook.Action.CONNECT_BIN,BIN,canopy,supply.getLong("Signature"));
        owner.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
        var home=BASE.offset(7,0,4);
        bed(home);
        var c=context();
        var vacancy=SettlementService.vacancy(c,"warehouse_keeper",home,BIN);
        keeper=SettlementService.invite(c,vacancy.id());
        SettlementService.hire(c,keeper);
        MunicipalAdvance.issue(c,keeper,64);
        money(false);
        var box=chest(WORK);
        box.setItem(0,item(HAMMER));
        int slot=2;
        for (var line:PLAN.bill().entrySet()) {
            if (PANE.equals(line.getKey())) continue;
            var stack=item(line.getKey());
            int n=line.getValue();
            while (n>0) {
                int count=Math.min(n,stack.getMaxStackSize());
                box.setItem(slot++,stack.copyWithCount(count));
                n-=count;
            }
        }
        accept(offer(house(0),BOOK));
        id=Territory.get(level).at(PLAN.corner()).id();
        var missing=page(house(0));
        bill(missing,0,0,4);
        require(missing.getInt("Missing")==4 && missing.getInt("Shipment")==0
                && "REVIEW".equals(missing.getString("Next")),"missing panels "+missing);
        require(chest(BIN).isEmpty() && chest(BIN).getContainerSize()==18,"canopy bin");
        chest(BIN).setItem(0,new ItemStack(Items.PAPER,3));
        var panes=owner.getInventory().removeItem(15,4);
        require(ItemStack.matches(panes,new ItemStack(Items.GLASS_PANE,4)) && chest(BIN).canPlaceItem(SLOT,panes)
                && chest(BIN).getMaxStackSize(panes)>=4,"TFC bin rejects panes");
        chest(BIN).setItem(SLOT,panes);
        var quote=page(house(0));
        bill(quote,0,4,0);
        require(quote.getBoolean("Panes") && quote.getInt("Total")==106 && quote.getInt("Local")==102
                && quote.getInt("Shipment")==4 && quote.getInt("Missing")==0 && builder.equals(quote.getUUID("Builder"))
                && !CourierJob.pending(level,keeper),"bad quote "+quote);
        signed=offer(house(0),SIGN);
        accept(signed);
        checkStock(4,0,0);
    }

    private static void money(boolean paid) {
        var book=SettlementPayroll.get(level);
        int amount=paid?192:128;
        require(!book.held(CORE.asLong()) && book.paidTotal(CORE.asLong())==amount
                && SettlementService.balance(context())==256-amount && context().core().turnover()==8,"money "+amount);
        for (var npc:new UUID[]{builder,keeper}) {
            var a=book.account(npc);
            require(a!=null && a.paidTotal()==64 && a.owed()==0,"wage "+a);
        }
        if (successor!=null) require(book.account(successor).paidTotal()==(paid?64:0),"successor advance");
    }

    private static CompoundTag build() {
        return chest(WORK).getPersistentData().getCompound("FrontierHomeBuild");
    }

    private static CompoundTag receipt(BlockPos p) {
        return chest(p).getPersistentData().getCompound("FrontierCourier");
    }

    private static void checkStock(int source,int dest,int done) {
        var box=chest(WORK);
        require(chest(BIN).countItem(Items.GLASS_PANE)==source && chest(BIN).getItem(SLOT).getCount()==source
                && ItemStack.matches(chest(BIN).getItem(0),new ItemStack(Items.PAPER,3)) && chest(BIN.east(2)).isEmpty()
                && box.countItem(Items.GLASS_PANE)==dest && owner.getInventory().countItem(Items.GLASS_PANE)==0
                && box.getItem(0).is(item(HAMMER).getItem()) && box.getItem(0).getDamageValue()==done
                && box.getItem(1).isEmpty() && HomeBuild.progress(level,id)==done,"stock "+source+"/"+dest+" done="+done);
        for (var line:PLAN.bill().entrySet()) if (!PANE.equals(line.getKey())) {
            int spent=done==1 && line.getKey().equals(PLAN.steps().getFirst().item())?1:0;
            require(box.countItem(item(line.getKey()).getItem())==line.getValue()-spent,"stock "+line);
        }
    }

    private static Vec3 position() {
        var npc=level.getEntity(keeper);
        require(npc!=null && npc.isAlive() && !npc.isPassenger(),"missing keeper");
        return npc.position();
    }

    private static void walk() {
        var now=position();
        if (last!=null) {
            double step=now.distanceTo(last);
            require(step<2,"jump "+last+" -> "+now);
            if (step>.001) {distance+=step;steps++;}
        }
        last=now;
    }

    private static CourierJob.View status() {
        var v=CourierJob.status(owner,trip);
        boolean loaded=v.phase()==CARRYING || v.phase()==RETURNING;
        boolean closed=v.phase()==CANCELLED || v.phase()==DONE;
        require(v.order().equals(trip) && v.worker().equals(keeper) && v.source().equals(BIN)
                && v.receiver().equals(WORK) && v.count()==4 && v.phase()!=HELD && CourierJob.pending(level,keeper)!=closed
                && (loaded?ItemStack.matches(v.cargo(),new ItemStack(Items.GLASS_PANE,4)):v.cargo().isEmpty()),"cargo "+v);
        var from=receipt(BIN);
        var to=receipt(WORK);
        String action=v.phase()==RESERVED?"Reserved":v.phase()==CANCELLED?"Returned":"Taken";
        require(trip.equals(from.getUUID("Order")) && trip.equals(to.getUUID("Order"))
                && action.equals(from.getString("Step")) && (v.phase()==DONE?"Delivered":"Open").equals(to.getString("Step")),
                "stamps "+from+" "+to);
        if (!closed) {
            var proof=from.getCompound("Irrigation");
            var r=build();
            require(proof.equals(to.getCompound("Irrigation")) && proof.getUUID("Build").equals(id)
                    && proof.getUUID("Builder").equals(builder) && proof.getUUID("Vacancy").equals(job)
                    && proof.getUUID("Keeper").equals(keeper) && proof.getInt("Slot")==SLOT
                    && proof.getUUID("Seal").equals(chest(BIN).getPersistentData().getUUID("FrontierWarehouseBin"))
                    && proof.getInt("Count")==4 && proof.getString("Material").equals(PANE)
                    && r.getUUID("Order").equals(id) && r.getUUID("Worker").equals(builder) && r.getUUID("Job").equals(job)
                    && r.getInt("Shipped")==0 && r.getInt("Done")==0 && !r.contains("Revision")
                    && r.getCompound("Supply").getList("Trips",Tag.TAG_COMPOUND).size()==1,"premature change "+r);
        }
        return v;
    }

    private static void bill(CompoundTag card,int stock,int transit,int missing) {
        var row=card.getList("Bill",Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast)
                .filter(line->PANE.equals(line.getString("Item"))).findFirst().orElseThrow();
        for (String key:new String[]{"Count","Remaining","Stock","Transit","Missing"})
            require(row.contains(key,Tag.TAG_INT),"absent "+key+" "+row);
        require(row.getInt("Count")==4 && row.getInt("Remaining")==4 && row.getInt("Stock")==stock
                && row.getInt("Transit")==transit && row.getInt("Missing")==missing,"bill "+row);
    }

    private static void blocked() {
        var q=house(successor==null?0:1);
        var card=page(q);
        require(card.getUUID("Current").equals(builder) && !card.getBoolean("CanPause")
                && !"REASSIGN".equals(card.getString("Next")) && (successor==null || card.getUUID("Builder").equals(successor)),
                "change during shipment "+card);
        require(!HomeBook.page(owner,q.with(successor==null?PAUSE:REASSIGN,card.getLong("Signature"))).getBoolean("Success"),
                "unconfirmed handover");
        require(!HomeBook.page(owner,signed).getBoolean("Success"),"signature replay");
    }

    private static HomeRequest recall(CourierJob.Phase phase) {
        var card=page(house(0));
        bill(card,0,4,0);
        require(card.getUUID("ShipmentId").equals(trip) && phase.name().equals(card.getString("ShipmentPhase"))
                && "RECALL".equals(card.getString("Next")) && card.getLong("Signature")!=0,"recall "+card);
        return house(0).with(RECALL,card.getLong("Signature"));
    }

    private static void carry() throws Exception {
        switch(stage) {
            case 0 -> seed();
            case 1 -> {
                if (!inspected()) return;
                connect();
            }
            case 2 -> {
                if (!receipt(BIN).hasUUID("Order")) return;
                trip=receipt(BIN).getUUID("Order");
                require(status().phase()==RESERVED,"missed reservation");
                stale=recall(RESERVED);
            }
            case 3 -> {
                var v=status();
                if (v.phase()==RESERVED) return;
                last=position();
                require(v.phase()==CARRYING && last.distanceToSqr(Vec3.atCenterOf(BIN))<=2.25,"pickup "+v+" "+last);
                require(!HomeBook.page(owner,stale).getBoolean("Success") && status().phase()==CARRYING,"stale recall");
                checkStock(0,0,0);
                blocked();
                recall(CARRYING);
            }
            case 4 -> {
                walk();
                require(status().phase()==CARRYING,"unexpected delivery before loss");
                if (last.distanceToSqr(Vec3.atCenterOf(BIN))<25 || steps<10) return;
                level.setBlock(PILLOW,Blocks.AIR.defaultBlockState(),2);
                level.setBlock(PILLOW.east(),Blocks.AIR.defaultBlockState(),2);
            }
            case 5 -> {
                require(status().phase()==CARRYING,"delivered without housing");
                if (context().town().resident(builder).missingSince()<0) return;
                // The ordinary roster and payroll tick handle retirement. Skip only the grace interval.
                ((ServerLevelData)level.getLevelData()).setGameTime(level.getGameTime()+SettlementRoles.get().homeGraceTicks);
            }
            case 6 -> {
                require(status().phase()==CARRYING,"delivered before departure");
                if (context().town().resident(builder)!=null) return;
                retired();
            }
            default -> {
                require(status().phase()==CARRYING,"orphan delivery");
                if (clock-since<45) return;
                checkStock(0,0,0);
                money(false);
                blocked();
                recall(CARRYING);
                var pos=position();
                require(pos.distanceToSqr(Vec3.atCenterOf(BIN))>12 && pos.distanceToSqr(Vec3.atCenterOf(WORK))>12,
                        "not between chests "+pos);
                var data=new CompoundTag();
                data.put("Receipt",build().copy());
                data.put("From",receipt(BIN).copy());
                data.put("To",receipt(WORK).copy());
                data.putUUID("Canopy",canopy);
                data.putLong("Signature",signed.signature());
                chest(RECORD).getPersistentData().put(WITNESS,data);
                chest(RECORD).setChanged();
                finish("CARRY","phase=CARRYING source=0 cargo=4 stock=0 done=0 paid=128 till=128");
                return;
            }
        }
        next();
    }

    private static void retired() {
        var pay=SettlementPayroll.get(level).account(builder);
        require(context().town().resident(builder)==null && context().town().vacancy(job).work()==WORK.asLong()
                && pay.status()==SettlementPayroll.Status.CLOSED && pay.reason()==SettlementPayroll.Reason.NO_HOME
                && pay.paidTotal()==64,"former contract "+pay);
    }

    private static void restore() {
        StandCalendar.set(level,(int)Math.floorMod(level.getDayTime(),24000L));
        var data=chest(RECORD).getPersistentData().getCompound(WITNESS);
        require(data.getCompound("Receipt").equals(build()) && data.getCompound("From").equals(receipt(BIN))
                && data.getCompound("To").equals(receipt(WORK)),"receipt mismatch after reload");
        canopy=data.getUUID("Canopy");
        id=build().getUUID("Order");
        builder=build().getUUID("Worker");
        job=build().getUUID("Job");
        keeper=byWork(BIN);
        trip=receipt(BIN).getUUID("Order");
        signed=house(0).with(SIGN,data.getLong("Signature"));
        require(Territory.get(level).at(SITE).id().equals(canopy) && Territory.get(level).at(SITE).state()==Territory.State.ACTIVE
                && PLAN.equals(Territory.get(level).home(id)) && status().phase()==CARRYING,"lost transaction");
        retired();
        money(false);
        checkStock(0,0,0);
        blocked();
        last=position();
        System.out.println(LOG+"reload keeper="+last+" trip="+trip+" order="+id);
    }

    private static void hire() {
        placeBed();
        staff(WORK,INVITE,HIRE);
        successor=byWork(WORK);
        require(!successor.equals(builder) && !successor.equals(keeper) && context().town().municipal(successor,job),
                "different vacancy");
        money(false);
    }

    private static void pay() {
        staff(WORK,ADVANCE);
        money(true);
    }

    private static void resume(boolean cancel) {
        switch(stage) {
            case 0 -> {
                restore();
                stale=recall(CARRYING);
                if (cancel) {
                    accept(stale);
                    require(status().phase()==RETURNING,"cancelled without physical return");
                } else hire();
            }
            case 1 -> {
                if (!cancel) {
                    require(status().phase()==CARRYING,"unpaid successor accepted cargo");
                    if (clock-since<45) return;
                    money(false);
                    pay();
                    blocked();
                    require(status().phase()==CARRYING,"manual takeover");
                } else {
                    require(status().phase()==RETURNING,"return lost");
                    blocked();
                }
            }
            case 2 -> {
                walk();
                var v=status();
                if (v.phase()==(cancel?RETURNING:CARRYING)) return;
                var target=cancel?BIN:WORK;
                require(v.phase()==(cancel?CANCELLED:DONE) && steps>=5 && distance>2
                        && last.distanceToSqr(Vec3.atCenterOf(target))<=2.25,"handover "+v+" at "+last+" walked="+distance);
                checkStock(cancel?4:0,cancel?0:4,0);
                require(!HomeBook.page(owner,stale).getBoolean("Success"),"late recall");
                System.out.println(LOG+"closed="+v.phase()+" at="+last+" walked="+distance+" steps="+steps);
            }
            case 3 -> {
                if (cancel) {
                    require(status().phase()==CANCELLED && build().getInt("Shipped")==0,"automatic repeat after return");
                    if (clock-since<45) return;
                    checkStock(4,0,0);
                    var card=page(house(0));
                    bill(card,0,0,4);
                    require(!"RECALL".equals(card.getString("Next")),"recall still offered");
                    hire();
                    pay();
                    blocked();
                    // Carry exactly the returned lot by hand. This is separate from the keeper's physical return.
                    var returned=chest(BIN).removeItem(SLOT,4);
                    require(ItemStack.matches(returned,new ItemStack(Items.GLASS_PANE,4)),"returned to wrong slot");
                    int slot=2;
                    while (slot<chest(WORK).getContainerSize() && !chest(WORK).getItem(slot).isEmpty()) slot++;
                    require(slot<chest(WORK).getContainerSize(),"no room for returned stack");
                    chest(WORK).setItem(slot,returned);
                    checkStock(0,4,0);
                }
            }
            default -> {
                require(status().phase()==(cancel?CANCELLED:DONE),"extra shipment");
                if (HomeBuild.progress(level,id)<1) return;
                accept(offer(house(0),PAUSE));
                var card=page(house(0));
                var r=build();
                var origin=r.getCompound("Origin");
                require(card.getUUID("Current").equals(successor) && card.getBoolean("Paused")
                        && r.getUUID("Order").equals(id) && r.getUUID("Job").equals(job) && r.getUUID("Worker").equals(successor)
                        && origin.getUUID("Worker").equals(builder) && origin.getUUID("Booking").equals(id)
                        && origin.getUUID("Job").equals(job) && r.getLong("Revision")==2 && r.getInt("Shipped")==1
                        && r.getInt("Done")==1 && r.getBoolean("Paused"),"first placement "+r);
                bill(card,4,0,0);
                checkStock(0,4,1);
                for (var part:PLAN.steps().getFirst().parts())
                    require(level.getBlockState(part.pos())==part.state(),"world "+part.pos());
                money(true);
                retired();
                finish(cancel?"CANCEL":"RECEIVE",(cancel?"phase=CANCELLED returned=4 manual=4":"phase=DONE delivered=4")
                        +" cargo=0 stock=4 done=1 paused=true paid=192 till=64 successor="+successor);
                return;
            }
        }
        next();
    }

    private static BlockEvent.EntityPlaceEvent replacement;
    private static SimpleContainer saved;
    private static SettlementPayroll.Snapshot originalPay;

    @SubscribeEvent(priority=EventPriority.HIGHEST,receiveCanceled=true)
    public static void observeReplacement(BlockEvent.EntityPlaceEvent event) {
        if ("loss".equals(mode) && result.equals("RUNNING") && event.getLevel()==level && event.getEntity()==owner
                && WORK.equals(event.getPos())) replacement=event;
    }

    private static void replaceReceiver() {
        var old=chest(WORK);
        saved=new SimpleContainer(old.getContainerSize());
        var area=new AABB(WORK).inflate(2);
        require(owner.getInventory().isEmpty() && owner.gameMode.getGameModeForPlayer()==GameType.SURVIVAL
                && owner.mayBuild() && !owner.getAbilities().instabuild && level.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),
                "survival and clear surroundings required");
        near(WORK);
        for (int i=0;i<old.getContainerSize();i++) saved.setItem(i,old.removeItemNoUpdate(i));
        require(old.isEmpty() && saved.countItem(Items.GLASS_PANE)==0
                && level.setBlock(WORK,Blocks.AIR.defaultBlockState(),3) && level.isEmptyBlock(WORK)
                && old.isRemoved() && level.getBlockEntity(WORK)==null,"receiver still present");
        var hand=InteractionHand.MAIN_HAND;
        owner.setItemInHand(hand,new ItemStack(Items.CHEST));
        var hit=new BlockHitResult(Vec3.atBottomCenterOf(WORK),Direction.UP,WORK.below(),false);
        var use=owner.gameMode.useItemOn(owner,level,owner.getMainHandItem(),hand,hit);
        require(use.consumesAction() && replacement!=null && !replacement.isCanceled()
                && replacement.getBlockSnapshot().getState().isAir() && replacement.getPlacedBlock().is(Blocks.CHEST)
                && chest(WORK)!=old && owner.getInventory().isEmpty() && level.getEntitiesOfClass(ItemEntity.class,area).isEmpty(),
                "replacement not placed "+use+" event="+replacement);
        near(CORE);
    }

    private static void lostShipment(boolean closed,boolean restored) {
        var v=CourierJob.status(owner,trip);
        require(trip.equals(v.order()) && keeper.equals(v.worker()) && BIN.equals(v.source()) && WORK.equals(v.receiver())
                && v.count()==4 && v.phase()==(closed?CANCELLED:CARRYING) && CourierJob.pending(level,keeper)!=closed
                && (closed?v.cargo().isEmpty() && v.reason().contains("без возврата"):
                        ItemStack.matches(v.cargo(),new ItemStack(Items.GLASS_PANE,4))),"lost load "+v);
        var witness=chest(RECORD).getPersistentData().getCompound(WITNESS);
        var data=chest(WORK).getPersistentData();
        require(chest(BIN).countItem(Items.GLASS_PANE)==0 && chest(BIN).getItem(SLOT).isEmpty() && chest(BIN.east(2)).isEmpty()
                && ItemStack.matches(chest(BIN).getItem(0),new ItemStack(Items.PAPER,3))
                && receipt(BIN).equals(witness.getCompound("From")) && !data.contains("FrontierCourier")
                && chest(WORK).countItem(Items.GLASS_PANE)==0 && owner.getInventory().countItem(Items.GLASS_PANE)==0
                && saved.countItem(Items.GLASS_PANE)==0,"shipment was returned or delivered");
        if (restored) require(data.size()==1 && build().equals(witness.getCompound("Receipt")),"changed order "+data);
        else require(data.size()==1 && id.equals(data.getUUID("FrontierHomeReplacement")) && chest(WORK).isEmpty(),
                "implicit restoration "+data);
        require(HomeBuild.progress(level,id)==0 && PLAN.equals(Territory.get(level).home(id))
                && Territory.get(level).parcel(id).state()==Territory.State.RESERVED
                && originalPay.equals(SettlementPayroll.get(level).snapshot(CORE.asLong(),OWNER)),"changed plan or wages");
        retired();
        money(false);
    }

    private static HomeRequest lossOffer() {
        var card=page(house(0));
        require(id.equals(card.getUUID("Booking")) && builder.equals(card.getUUID("Current")) && card.getInt("Done")==0
                && trip.equals(card.getUUID("ShipmentId")) && card.getString("ShipmentPhase").equals("CARRYING")
                && card.getInt("ShipmentCount")==4 && PANE.equals(card.getString("ShipmentItem"))
                && "WRITE_OFF".equals(card.getString("Next")) && card.getLong("Signature")!=0,"loss offer "+card);
        return house(0).with(WRITE_OFF,card.getLong("Signature"));
    }

    private static void loss() {
        switch(stage) {
            case 0 -> {
                restore();
                originalPay=SettlementPayroll.get(level).snapshot(CORE.asLong(),OWNER);
                stale=recall(CARRYING);
                replaceReceiver();
                require(!HomeBook.page(owner,stale).getBoolean("Success"),"recall with a missing receipt");
                lostShipment(false,false);
                var quote=lossOffer();
                require(!HomeBook.page(owner,quote.with(RESTORE,quote.signature())).getBoolean("Success"),
                        "restored before write-off");
                lostShipment(false,false);
            }
            case 1 -> {
                if (clock-since<45) return;
                lostShipment(false,false);
                accept(lossOffer());
                lostShipment(true,false);
            }
            case 2 -> {
                if (clock-since<45) return;
                lostShipment(true,false);
                var q=offer(house(0),RESTORE);
                require(!HomeBook.page(owner,q.with(WRITE_OFF,q.signature())).getBoolean("Success"),"second write-off");
                accept(offer(house(0),RESTORE));
                require(chest(WORK).isEmpty(),"restoration minted materials");
                lostShipment(true,true);
                for (int i=0;i<saved.getContainerSize();i++) chest(WORK).setItem(i,saved.removeItemNoUpdate(i));
                require(saved.isEmpty(),"retained stock");
                checkStock(0,0,0);
            }
            default -> {
                if (clock-since<60) return;
                lostShipment(true,true);
                checkStock(0,0,0);
                var card=page(house(0));
                bill(card,0,0,4);
                require(builder.equals(card.getUUID("Current")) && card.getString("ShipmentPhase").equals("CANCELLED")
                        && !card.contains("Signature") && !HomeBook.page(owner,signed).getBoolean("Success"),
                        "unexpected repeat "+card);
                finish("LOSS","phase=CANCELLED source=0 cargo=0 stock=0 missing=4 done=0 paid=128 till=128");
                return;
            }
        }
        next();
    }

    private static void finish(String branch,String state) {
        result=branch+" PASS "+state+" reason=NO_HOME id="+id+" trip="+trip+" builder="+builder
                +" keeper="+keeper+" canopy="+canopy+" walked="+distance+" steps="+steps;
    }

    private static void next() {
        System.out.println(LOG+mode+" stage="+stage+" tick="+clock+" keeper="+last);
        stage++;
        since=clock;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            if (clock<90) return;
            if (clock==90) {
                owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
                near(CORE);
                owner.containerMenu=new FactoriaCoreMenu(MENU,owner.getInventory(),CORE);
                level.players().add(owner);
            }
            if (clock%150==0) System.out.println(LOG+mode+" stage="+stage+" tick="+clock
                    +(id==null?"":" "+HomeBuild.status(context(),id))+(trip==null?"":" "+CourierJob.status(owner,trip)));
            require(clock-since<1350 && clock<3200,"timeout "+mode);
            if (mode.equals("carry")) carry();
            else if (mode.equals("loss")) loss();
            else resume(mode.equals("cancel"));
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result=mode+" ASSERTFAIL stage="+stage+" tick="+clock+" "+failure;
            failure.printStackTrace();
        }
        if (owner!=null) {
            owner.containerMenu=owner.inventoryMenu;
            level.players().remove(owner);
        }
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
        org.slf4j.LoggerFactory.getLogger("frontier").info(LOG+result);
    }
}
