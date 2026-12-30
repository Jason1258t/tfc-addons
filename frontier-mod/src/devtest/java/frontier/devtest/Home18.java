package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.HomeRequest.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable stand. Coordinates and goods are fixtures. Never set turnover, payroll, progress or NPC position. */
@EventBusSubscriber(modid="frontier_devtest")
public final class Home18 {
    private static final BlockPos SITE=BASE.offset(15,0,3), WORK=BASE.offset(12,0,3),
            PILLOW=BASE.offset(7,0,2), OLD=BASE.offset(7,0,4), BENCH=BASE.offset(11,0,0),
            TILL=BASE.offset(2,0,4);
    private static HomePlan plan;
    private static boolean admission() {return "admit".equals(mode) || "enlist".equals(mode);}
    private static boolean glass() {return "glass".equals(mode) || admission();}
    private static final String HAMMER="tfc:metal/hammer/copper";
    private static final String PREFIX="FRONTIER HOME18 ";
    private static String mode,result="IDLE";
    private static int clock,stage,stageStart;
    private static UUID id,builder,resident;
    private static Vec3 previous;
    private static double distance;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-home18-test").requires(s->s.hasPermission(4));
        for (String step:new String[]{"start","continue","reload","glass","admit","enlist","decree","rebind","rebound"}) cmd.then(Commands.literal(step).executes(c->{
            if (mode!=null) return 0;
            level=c.getSource().getServer().overworld();
            mode=step;result="RUNNING";
            plan=new HomePlan(SITE,Direction.NORTH,"oak",glass());
            return 1;
        }));
        event.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(PREFIX+result+" tick="+clock+" stage="+stage),true);
            return 1;
        })));
    }

    private static HomeRequest review(BlockPos p,int index) {
        return new HomeRequest(81,p.equals(SITE)?(glass()?HomeRequest.View.PANES:HomeRequest.View.SITE):HomeRequest.View.STAFF,
                p,PILLOW,0,0,index,REVIEW,0);
    }
    static CompoundTag page(HomeRequest q) {
        var data=HomeBook.page(owner,q);
        require(data.getBoolean("Success"),q+" "+data);
        return data;
    }
    static HomeRequest offer(HomeRequest q,HomeRequest.Action action) {
        var terms=page(q);
        require(action.name().equals(terms.getString("Next")) && terms.getLong("Signature")!=0,"missing "+action+" "+terms);
        return q.with(action,terms.getLong("Signature"));
    }
    static void accept(HomeRequest q) {
        page(q);
        require(!HomeBook.page(owner,q).getBoolean("Success"),"duplicate "+q);
    }
    private static void act(BlockPos at,HomeRequest.Action action) {accept(offer(review(at,0),action));}

    static UUID byWork(BlockPos point) {
        var t=context().town();
        return t.residents().stream().filter(r->t.vacancy(r.vacancy()).work()==point.asLong())
                .findFirst().orElseThrow().npc();
    }

    static void sell(boolean extra,boolean newVisit) throws Exception {
        var core=context().core();
        long seed=CORE.asLong()^OWNER.getMostSignificantBits()^OWNER.getLeastSignificantBits();
        long time=level.getGameTime()+(newVisit?2L*VisitorRules.DAY_TICKS:0L);
        for (int n=0;n<64 && !VisitorRules.ROLE_TRADER_BROKER.equals(
                VisitorRules.traderRole(seed,time/VisitorRules.DAY_TICKS));n++) time+=VisitorRules.DAY_TICKS;
        ((ServerLevelData)level.getLevelData()).setGameTime(time);
        core.setSchedule(time+48000,time+48000);
        if (newVisit) {
            for (int i=0;i<8 && !core.activeNpcs().isEmpty();i++) VisitorLifecycle.tick(level,core);
            require(core.activeNpcs().isEmpty(),"old visitors");
        }
        require(VisitorLifecycle.manualTrader(owner,level,core)==VisitorLifecycle.ManualResult.SPAWNED,"trader");
        var npc=core.activeNpcs().getFirst();
        require(VisitorRules.ROLE_TRADER_BROKER.equals(npc.role()),"broker");
        var handle=EasyNpcBridge.find(npc.uuid(),level).handle();
        var merchant=(Merchant)Class.forName("de.markusbordihn.easynpc.entity.easynpc.EasyNPC")
                .getMethod("getEasyNPCTradingData").invoke(handle.raw());
        near(npc.stallPos());
        var menu=new MerchantMenu(17,owner.getInventory(),merchant);
        require(owner.getInventory().isEmpty(),"empty seller");
        merchant.setTradingPlayer(owner);
        try {
            // Real results of five exchanges. Inputs are supplied by the existing MerchantMenu fixture.
            for (int slot:new int[]{0,0,1,2,2}) SalesD3.take(menu,merchant,owner,slot);
            if (extra) for (int n=0;n<2;n++) SalesD3.take(menu,merchant,owner,3);
        } finally {merchant.setTradingPlayer(null);}
        near(CORE);
    }

    private static ItemStack earn() throws Exception {
        sell(glass(),false);
        var core=context().core();
        if (glass()) return HomeGlassTrade.buy(TILL);
        var inv=owner.getInventory();
        int slot=0;
        for (int i=0;i<inv.getContainerSize();i++) if (!inv.getItem(i).isEmpty()) {
            chest(TILL).setItem(slot++,inv.removeItemNoUpdate(i));
        }
        require(inv.isEmpty() && core.turnover()==5 && core.soldCategories().size()==3
                && SettlementService.balance(context())==64,"physical sale receipts "+core.soldCategories());
        return ItemStack.EMPTY;
    }

    private static void stock(ItemStack raw) {
        var box=chest(WORK);
        var tool=item(HAMMER);
        if (!glass()) tool.setDamageValue(tool.getMaxDamage()-2);
        box.setItem(0,tool);
        box.setItem(1,item("minecraft:glass"));
        int slot=2;
        for (var entry:plan.bill().entrySet()) {
            if (entry.getKey().equals("minecraft:glass_pane")) continue;
            int n=entry.getValue();
            if (entry.getKey().equals("minecraft:glass")) n--;
            var stack=item(entry.getKey());
            while (n>0) {
                int count=Math.min(n,stack.getMaxStackSize());
                box.setItem(slot++,stack.copyWithCount(count));
                n-=count;
            }
        }
        if (glass()) {
            // Neither the supplier's casting nor a glass block is a usable pane.
            box.setItem(slot,raw);
            box.setItem(slot+1,item("minecraft:glass").copyWithCount(4));
            var missing=page(review(SITE,0));
            require(missing.getBoolean("Panes") && "REVIEW".equals(missing.getString("Next"))
                    && missing.getList("Bill",10).stream().map(CompoundTag.class::cast)
                    .anyMatch(t->t.getString("Item").equals("minecraft:glass_pane") && t.getInt("Missing")==4),
                    "unprocessed or incorrect glazing "+missing);
            var start=BASE.offset(24,0,2);
            owner.setPos(Vec3.atBottomCenterOf(start.east(1).north()));
            var panes=HomeGlassProbe.cut(owner,start,box.removeItemNoUpdate(slot));
            near(CORE);
            require(box.removeItemNoUpdate(slot+1).getCount()==4,"wrong stock consumed");
            var last=panes.split(1);
            box.setItem(slot++,panes);
            raw=last;
        }
        var shortage=page(review(SITE,0));
        require("REVIEW".equals(shortage.getString("Next")) && shortage.getList("Bill",10).stream()
                .map(CompoundTag.class::cast).anyMatch(t->t.getString("Item").equals(glass()?"minecraft:glass_pane":"minecraft:glass")
                        && t.getInt("Missing")==1),"deficit "+shortage);
        require(!HomeBook.page(owner,review(SITE,0).with(SIGN,shortage.getLong("Signature"))).getBoolean("Success")
                && HomeBuild.progress(level,id)==-1,"unauthorized signature");
        box.setItem(slot,glass()?raw:item("minecraft:glass"));
        var stale=offer(review(SITE,0),SIGN);
        var removed=box.removeItemNoUpdate(slot);
        require(!HomeBook.page(owner,stale).getBoolean("Success") && HomeBuild.progress(level,id)==-1,"stale bill");
        box.setItem(slot,removed);
        act(SITE,SIGN);
    }

    private static void seed() throws Exception {
        StandCalendar.set(level,2000);
        for (var p:BlockPos.betweenClosed(BASE.offset(0,-1,-3),BASE.offset(31,-1,15)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        Wave3Post.seed(level,owner,CORE);
        LandCommand.found(owner,CORE,BASE.north(3),BASE.offset(31,0,15));
        level.setBlock(TILL,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        level.setBlock(BENCH,Blocks.CRAFTING_TABLE.defaultBlockState(),3);
        var bed=Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING,Direction.EAST);
        level.setBlock(PILLOW,bed.setValue(BedBlock.PART,BedPart.FOOT),2);
        level.setBlock(PILLOW.east(),bed.setValue(BedBlock.PART,BedPart.HEAD),2);
        owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
        act(TILL,TREASURY);
        var raw=earn();
        act(PILLOW,HomeRequest.Action.BED);
        act(WORK,OPEN);
        act(WORK,INVITE);
        act(WORK,HIRE);
        builder=byWork(WORK);
        act(WORK,ADVANCE);
        require(SettlementService.balance(context())==0 && chest(TILL).isEmpty(),"advance must consume exact earnings");
        if (glass()) {
            var outside=SITE.offset(-1,2,1);
            level.setBlock(outside,Blocks.STONE.defaultBlockState(),3);
            var blocked=page(review(SITE,0));
            require(blocked.getInt("Choices")>0 && !blocked.contains("Signature"),"extra pane connection");
            level.setBlock(outside,Blocks.AIR.defaultBlockState(),3);
            act(SITE,BOOK);
            id=Territory.get(level).at(SITE).id();
            require(plan.equals(Territory.get(level).home(id)),"glazing on deed");
            stock(raw);
            return;
        }
        // Separate payroll reserve for an existing artisan and the following day.
        chest(TILL).setItem(0,item(SPUR).copyWithCount(64));
        chest(TILL).setItem(1,item(SPUR).copyWithCount(64));
        bed(OLD);
        var v=SettlementService.vacancy(context(),"artisan",OLD,BENCH);
        resident=SettlementService.invite(context(),v.id());
        SettlementService.hire(context(),resident);
        var land=Territory.get(level);
        land.found(new UUID(19,5),BASE.east(32),BASE.offset(38,0,15));
        var foreign=new HomeRequest(81,HomeRequest.View.SITE,BASE.offset(32,0,5),PILLOW,0,0,0,REVIEW,0);
        require(page(foreign).getInt("Choices")>0 && land.at(foreign.a())==null,"foreign land");
        act(SITE,BOOK);
        id=land.at(SITE).id();
        stock(raw);
    }

    private static void balances(int done,long till) {
        require(HomeBuild.progress(level,id)==done,"progress");
        var account=SettlementPayroll.get(level).account(builder);
        require(account.paidTotal()==64 && account.owed()==0 && SettlementService.balance(context())==till
                && context().core().turnover()==(glass()?8:5),"money "+account+" till="+SettlementService.balance(context()));
        var box=chest(WORK);
        var steps=plan.steps();
        for (var key:plan.bill().keySet()) {
            int left=(int)steps.subList(done,steps.size()).stream().filter(s->s.item().equals(key)).count();
            if (key.equals("minecraft:glass")) left++;
            require(box.countItem(item(key).getItem())==left,"stock "+key+" expected "+left);
        }
        for (var step:steps.subList(0,done)) for (var part:step.parts())
            require(level.getBlockState(part.pos())==part.state(),"world "+part.pos());
        if (done==2) require(box.getItem(0).isEmpty(),"broken hammer");
        else require(box.getItem(0).getDamageValue()==done-(glass()?0:2),"tool damage "+box.getItem(0));
    }

    // A copy of the accepted glazed house has an empty bed and a real, unassigned workbench.
    private static void admit() {
        var c=context();
        id=Territory.get(level).at(SITE).id();
        builder=byWork(WORK);
        balances(106,0);
        require(plan.equals(Territory.get(level).home(id)) && chest(TILL).isEmpty(),"wrong glass world");
        // Separate fixture funds for two vacancies. No advance to the new hire.
        for (int i=0;i<2;i++) chest(TILL).setItem(i,item(SPUR).copyWithCount(64));
        if (mode.equals("enlist")) {
            enlist(c);
            return;
        }
        SettlementService.registerHome(c,plan.head());
        var job=SettlementService.vacancy(c,"artisan",plan.head(),BENCH);
        HomeResidenceProbe.closedRoom(c,plan,()->SettlementService.invite(c,job.id()));
        require(c.roster().inhabitant(c.town(),job.id())==null,"reserved on refusal");
        resident=SettlementService.invite(c,job.id());
        HomeResidenceProbe.closedRoom(c,plan,()->SettlementService.hire(c,resident));
        require(c.town().resident(resident).phase()==SettlementRoster.Phase.INVITED
                && SettlementPayroll.get(level).account(resident)==null,"paid on refusal");
        SettlementService.hire(c,resident);
        require(resident.equals(HomeResidence.occupant(c.town(),plan.head()))
                && c.town().municipal(resident,job.id()) && SettlementPayroll.get(level).account(resident).paidTotal()==0,
                "missing artisan");
        balances(106,128);
        result="ADMIT PASS invite=denied hire=denied hired=1 paid=0 till=128 id="+id+" npc="+resident;
    }

    // Distinct from admit: only the signed book may change the roster. The work chest is a fixture.
    private static void enlist(SettlementService.Context c) {
        require(level.getBlockState(BENCH).is(Blocks.CRAFTING_TABLE),"wrong work fixture");
        level.setBlock(BENCH,Blocks.CHEST.defaultBlockState(),3);
        var register=offer(review(plan.head(),0),HomeRequest.Action.BED);
        HomeResidenceProbe.closedRoom(c,plan,()->{
            var response=HomeBook.page(owner,register);
            require(!response.getBoolean("Success"),"registered behind a closed door");
            throw new IllegalArgumentException(response.getString("Error"));
        });
        require(!c.town().homes().contains(plan.head().asLong()),"refused bed leaked into roster");
        act(plan.head(),HomeRequest.Action.BED);
        var artisan=new HomeRequest(81,HomeRequest.View.STAFF,BENCH,plan.head(),0,0,1,REVIEW,0);
        var automatic=new HomeRequest(81,HomeRequest.View.STAFF,BENCH,plan.head(),0,0,0,REVIEW,0);
        var signed=offer(artisan,OPEN);
        require(!HomeBook.page(owner,automatic.with(OPEN,signed.signature())).getBoolean("Success")
                && !HomeBook.page(owner,signed).getBoolean("Success")
                && c.town().vacancies().size()==1 && c.town().freeHome(plan.head().asLong()),"swapped role or replay");
        accept(offer(artisan,OPEN));
        for (var action:new HomeRequest.Action[]{INVITE,HIRE}) {
            var next=page(automatic);
            require(next.getString("Role").equals("artisan") && !next.getBoolean("ChooseRole")
                    && next.getString("Next").equals(action.name()) && next.getLong("Signature")!=0,"job changed "+next);
            accept(automatic.with(action,next.getLong("Signature")));
        }
        resident=byWork(BENCH);
        var room=page(review(SITE,0));
        require(resident.equals(room.getUUID("Occupant")) && c.town().residence(resident).profession().equals("artisan")
                && c.town().residences().size()==2 && !c.town().freeHome(plan.head().asLong())
                && SettlementPayroll.get(level).account(resident).paidTotal()==0 && chest(BENCH).isEmpty(),"wrong hire");
        balances(106,128);
        result="ENLIST PASS door=denied swap=denied replay=denied hired=artisan paid=0 till=128 id="+id+" npc="+resident;
    }

    private static void decree() {
        var request=new HomeRequest(81,HomeRequest.View.RELEASE,SITE,PILLOW,0,0,0,REVIEW,0);
        balances(2,128);
        var original=chest(WORK).saveCustomOnly(level.registryAccess());
        var contract=context().town().residence(builder).contract();
        var blocked=HomeBook.page(owner,request);
        require(!blocked.getBoolean("Success") && blocked.getString("Error").contains("пауз"),"live order "+blocked);
        act(SITE,PAUSE);
        var stale=offer(request,RELEASE_HOME);
        require(level.isEmptyBlock(plan.room()),"room fixture");
        level.setBlock(plan.room(),Blocks.STONE.defaultBlockState(),3);
        require(!HomeBook.page(owner,stale).getBoolean("Success"),"changed plot");
        level.setBlock(plan.room(),Blocks.AIR.defaultBlockState(),3);
        balances(2,128);
        accept(offer(request,RELEASE_HOME));
        var land=Territory.get(level);
        require(land.at(SITE)==null && land.at(plan.end())==null && land.at(plan.approach())==null
                && land.home(id)==null && HomeBuild.progress(level,id)==-1,"title retained");
        var stock=chest(WORK);
        require(!stock.getPersistentData().contains("FrontierHomeBuild")
                && original.get("Items").equals(stock.saveCustomOnly(level.registryAccess()).get("Items")),"stock changed");
        require(contract.equals(context().town().residence(builder).contract()) && SettlementService.balance(context())==128
                && SettlementPayroll.get(level).account(builder).paidTotal()==64,"payroll changed");
        for (var step:plan.steps().subList(0,2)) for (var part:step.parts())
            require(level.getBlockState(part.pos())==part.state(),"automatic demolition");
        require(!page(review(SITE,0)).contains("Signature"),"uncleared plot reopened");
        result="DECREE PASS active=denied stale=denied replay=denied retained=2 paid=64 till=128 id="+id;
    }

    private static void begin() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        level.players().add(owner);
        near(CORE);
        if (mode.equals("rebind") || mode.equals("rebound")) {
            result=HomeTreasury18.run(mode.equals("rebound"));
            return;
        }
        if (admission()) {
            owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
            admit();
            return;
        }
        if (mode.equals("start") || glass()) seed();
        else {
            owner.containerMenu=new FactoriaCoreMenu(81,owner.getInventory(),CORE);
            id=Territory.get(level).at(SITE).id();
            builder=byWork(WORK);
            resident=byWork(BENCH);
            require(plan.equals(Territory.get(level).home(id)),"wrong house");
            if (mode.equals("decree")) {
                decree();
                return;
            }
            if (mode.equals("reload")) {
                balances(106,64);
                HomeResidenceProbe.assigned(owner,CORE,id,resident,builder);
                stage=3;
            } else {
                balances(2,128);
                var tool=item(HAMMER);
                require(tool.getMaxDamage()>104,"tool capacity");
                chest(WORK).setItem(0,tool);
            }
        }
        stageStart=clock;
    }

    private static void run() throws Exception {
        if (clock<90) return;
        if (clock==90) begin();
        if (!result.equals("RUNNING")) return;
        if (stage==0) {
            var pos=level.getEntity(builder).position();
            if (previous!=null) distance+=pos.distanceTo(previous);
            previous=pos;
            int done=HomeBuild.progress(level,id);
            var status=HomeBuild.status(context(),id);
            if (clock%100==0) System.out.println(PREFIX+status+" tick="+clock+" pos="+pos);
            require(clock<(mode.equals("start")?1350:11900),"build timeout "+status);
            if (mode.equals("start")) {
                if (done!=2 || !status.contains("молот")) return;
                balances(2,128);
                require(distance>2,"no walk");
                result="PAUSED sales=5 earned=64 paid=64 done=2 hammer=broken missing=1 stale=denied replay=denied id="+id;
                return;
            }
            if (done!=106 || !plan.complete(level) || Territory.get(level).parcel(id).state()!=Territory.State.ACTIVE) return;
            if (glass()) {
                balances(106,0);
                require(distance>8 && chest(TILL).isEmpty(),"walk or treasury");
                result="GLAZED sold=7 earned=88 purchase=24 advance=64 till=0 panes=4 done=106 damage=106 id="+id;
                return;
            }
            balances(106,128);
            require(distance>8,"builder did not walk");
            HomeResidenceProbe.refusals(owner,CORE,id,resident);
            int i=0;
            if (!resident.equals(page(review(SITE,0)).getUUID("Candidate"))) i=1;
            var draft=review(SITE,i);
            require(resident.equals(page(draft).getUUID("Candidate")),"wrong worker");
            HomeResidenceProbe.changedRoute(owner,CORE,id,draft,BENCH);
            accept(offer(draft,MOVE));
            HomeResidenceProbe.assigned(owner,CORE,id,resident,builder);
            StandCalendar.set(level,13000);
            stage=1;stageStart=clock;
            return;
        }
        require(clock-stageStart<750,"route timeout stage "+stage);
        if (clock%20!=0 || !HomeResidenceProbe.arrived(owner,CORE,id,resident,stage!=2)) return;
        if (stage==3) {
            balances(106,64);
            require(resident.equals(page(review(SITE,0)).getUUID("Occupant")),"book resident");
            result=(mode.equals("reload")?"RELOADED":"MOVED")+" done=106 paid=64 till=64 damage=104 id="+id
                    +" npc="+resident+" walked="+distance;
            return;
        }
        StandCalendar.set(level,stage==1?2000:13000);
        stage++;stageStart=clock;
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!result.equals("RUNNING")) return;
        try {
            if (++clock==1) for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,true);
            run();
            if (result.equals("RUNNING")) return;
        } catch (Throwable failure) {
            result="ASSERTFAIL "+failure;
            failure.printStackTrace();
        }
        System.out.println(PREFIX+result);
        if (owner!=null) {owner.containerMenu=owner.inventoryMenu;level.players().remove(owner);}
        for (int x=100;x<=102;x++) for (int z=99;z<=100;z++) level.setChunkForced(x,z,false);
    }
}
