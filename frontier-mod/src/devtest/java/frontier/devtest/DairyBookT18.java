package frontier.devtest;

import frontier.*;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static frontier.LandBook.Action.*;
import static frontier.devtest.SupplyTest.*;

/** Disposable overworld. Bind the real post, treasury and beds, then use the owner's open menu.
 * All three applicants arrive through the normal vacancy timer. No direct invite, hire or NPC motion. */
@EventBusSubscriber(modid="frontier_devtest")
public final class DairyBookT18 {
    private static final String LOG="FRONTIER DAIRYBOOK18 ";
    private static final int MENU=48;
    private static final String[] ROLES={"husbandry","cheesemaker","cook"};
    private static final BlockPos WORK=BASE.offset(10,0,4);
    private static final BlockPos[] STATIONS={WORK,BASE.offset(12,0,1),BASE.offset(16,0,1)};
    private static final BlockPos[] HOMES={HOME,BASE.offset(2,0,0),BASE.offset(7,0,0)};
    private static final UUID[] vacancies=new UUID[3],hired=new UUID[3];
    private static NetworkBookF16 book;
    private static String result;
    private static final BlockPos COW=BASE.offset(25,0,4), BARREL=BASE.offset(14,0,11);
    private static boolean allHired,milking,automatic,mixed,vat;
    private static int staffCount=3;
    private static int stage,until;
    private static Entity calf,outsider;
    private static UUID pen;
    private static final BlockPos A=COW.offset(2,0,2), B=COW.offset(-2,0,-2);
    private static Entity cow,npc;
    private static ItemStack original;
    private static UUID order;
    private static Vec3 last;
    private static double distance;
    private static DairyJob.Phase previous;

    @SubscribeEvent public static void register(RegisterCommandsEvent e) {
        var cmd=Commands.literal("frontier-dairy-book18-test").requires(src->src.hasPermission(4));
        for (String mode:new String[]{"staff","start","herd","mixed","vat"}) cmd.then(Commands.literal(mode).executes(c->{
            if (result!=null || ticks!=0) return 0;
            mixed=mode.equals("mixed");
            if (mixed) staffCount=1;
            vat=mode.equals("vat");
            automatic=vat || mode.equals("herd");
            milking=automatic || mode.equals("start");
            result="RUNNING";
            c.getSource().sendSuccess(()->Component.literal(LOG+"START "+mode),false);
            return 1;
        }));
        e.getDispatcher().register(cmd.then(Commands.literal("report").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(LOG+result+" ticks="+ticks),false);
            return result!=null && result.startsWith("PASS ")?1:0;
        })));
    }

    private static LandBook.Request staff(LandBook.Action action,int role,long signature) {
        var p=STATIONS[role];
        return new LandBook.Request(MENU,action,p,p,p,LandBook.NONE,signature,role);
    }
    private static CompoundTag inspect(int role) throws Exception {
        var p=STATIONS[role];
        var page=book.page(new LandBook.Request(MENU,INSPECT,p,p,p,LandBook.NONE,0,0),true);
        require(page.getLong("StaffWork")==p.asLong(),"map work "+page);
        return page;
    }
    private static long row(CompoundTag page,int role,String phase) {
        require(page.getString("Role").equals(ROLES[role]) && page.getLong("Pos")==STATIONS[role].asLong()
                && page.getLong("Treasury")==192 && page.getInt("Wage")==64,"hiring terms "+page);
        for (var entry:page.getList("Keepers",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            if (row.getLong("Bed")!=HOMES[role].east().asLong()) continue;
            require(row.getString("Phase").equals(phase) && (phase.equals("WAITING")
                    ?row.getString("Reason").equals("Ждём соискателя у свободной кровати")
                    :row.getString("Reason").isBlank()),"wrong phase "+row);
            if (phase.equals("INVITED") || phase.equals("HIRED")) require(!row.getString("Name").isBlank(),"no worker name");
            long signature=row.getLong("Signature");
            require((signature!=0)==(phase.equals("FREE") || phase.equals("INVITED")),"signature "+row);
            return signature;
        }
        throw new AssertionError("home missing "+page);
    }
    private static long review(int role,String phase) throws Exception {
        return row(book.page(staff(DAIRY_STAFF,role,0),true),role,phase);
    }
    private static void setup() throws Exception {
        owner=FakePlayerFactory.get(level,new GameProfile(OWNER,"FrontierBoss"));
        book.post();
        require(owner.containerMenu.containerId==MENU && owner.containerMenu.stillValid(owner),"book menu");
        var c=context();
        c.core().setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(CITY,Blocks.CHEST.defaultBlockState(),3);
        for (int i=0;i<3;i++) chest(CITY).setItem(i,item(SPUR).copyWithCount(64));
        SettlementService.bindTreasury(c,CITY);
        for (int i=0;i<staffCount;i++) bed(HOMES[i]);
        level.setBlock(WORK,Blocks.CHEST.defaultBlockState(),3);
        if (!mixed) level.setBlock(STATIONS[1],Blocks.CHEST.defaultBlockState(),3);
        if (!mixed) level.setBlock(STATIONS[2].above(4),Blocks.STONE.defaultBlockState(),3);
        if (!mixed) level.setBlock(STATIONS[2],BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:pot")).orElseThrow().defaultBlockState(),3);
        var wrong=review(0,"FREE");
        book.page(new LandBook.Request(MENU,DAIRY_OPEN,WORK,WORK,WORK,LandBook.NONE,wrong,1),false);
        book.page(staff(DAIRY_OPEN,0,wrong),false);
        require(c.town().vacancies().isEmpty(),"role swap opened a vacancy");
        for (int role=0;role<staffCount;role++) {
            require(inspect(role).getString("StaffRole").equals(role==2?"cook":"chest"),"role not offered "+role);
            var open=staff(DAIRY_OPEN,role,review(role,"FREE"));
            row(book.page(open,true),role,"WAITING");
            book.page(open,false);
            var v=c.town().vacancies().getLast();
            require(v.work()==STATIONS[role].asLong() && v.bed()==HOMES[role].east().asLong()
                    && v.role().equals(ROLES[role]),"wrong role or bed "+v);
            vacancies[role]=v.id();
        }
        require(c.town().vacancies().size()==staffCount && c.town().residents().isEmpty(),"invalid openings");
        level.players().add(owner);
        System.out.println(LOG+"vacancies="+staffCount+" roleSwap=blocked replay=blocked");
    }
    private static boolean hire() throws Exception {
        var c=context();
        for (int role=0;role<staffCount;role++) {
            if (hired[role]!=null) continue;
            var invited=c.roster().inhabitant(c.town(),vacancies[role]);
            if (invited==null) continue;
            require(invited.phase()==SettlementRoster.Phase.INVITED && level.getEntity(invited.npc())!=null
                    && inspect(role).getString("StaffRole").equals(ROLES[role]),"no live applicant "+role);
            var stale=staff(DAIRY_HIRE,role,review(role,"INVITED"));
            chest(CITY).setItem(4,item(SPUR));
            book.page(stale,false);
            chest(CITY).setItem(4,net.minecraft.world.item.ItemStack.EMPTY);
            book.page(stale,false);
            var signed=staff(DAIRY_HIRE,role,review(role,"INVITED"));
            row(book.page(signed,true),role,"HIRED");
            book.page(signed,false);
            hired[role]=invited.npc();
            require(c.town().municipal(hired[role],vacancies[role])
                    && SettlementPayroll.get(level).account(hired[role]).status()==SettlementPayroll.Status.OPEN,
                    "no employment "+role);
            System.out.println(LOG+"hired="+ROLES[role]+" at="+STATIONS[role]+" ticks="+ticks);
        }
        for (int role=0;role<staffCount;role++) if (hired[role]==null) return false;
        require(c.town().residents().size()==staffCount && SettlementService.balance(c)==192,"unexpected debit or extra resident");
        return true;
    }

    private static Object read(Object object,String method) throws Exception {
        return object.getClass().getMethod(method).invoke(object);
    }
    private static void set(String name,Class<?> type,Object value) throws Exception {
        cow.getClass().getMethod(name,type).invoke(cow,value);
    }

    /** The herd-access fixture lives here. Never release the milk job by modifying its binding or receipts. */
    private static void prepareCowAccess() throws Exception {
        var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
        clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
        long now=(long)read(clock,"getTicks");
        cow=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse("tfc:cow")).orElseThrow().create(level);
        cow.setPos(Vec3.atBottomCenterOf(COW));
        ((Mob)cow).setNoAi(true);
        ((Mob)cow).setPersistenceRequired();
        require(level.addFreshEntity(cow),"cow spawn");
        Class<?> gender=read(cow,"getGender").getClass();
        set("setGender",gender,gender.getField("FEMALE").get(null));
        set("setOldTick",long.class,-1L);
        set("setBirthTick",long.class,now-10000000);
        set("setProducedTick",long.class,now-24000);
        set("setFamiliarity",float.class,0.3f);
        require((boolean)read(cow,"isReadyForAnimalProduct"),"TFC cow not ready");
    }

    /** A north-facing, owner-placed tap and eleven real sections. Only the fixture changes the shell. */
    private static final class Vat {
        static final BlockPos CORNER=BARREL.offset(1,2,1);
        static MilkVat tap;
        static UUID serial;

        static void place() {
            for (var p:BlockPos.betweenClosed(BARREL,CORNER))
                require(level.isEmptyBlock(p) && level.getBlockEntity(p)==null,"occupied vat cell "+p);
            require(level.isEmptyBlock(BARREL.north()) && level.isEmptyBlock(BARREL.north().above())
                    && level.getBlockState(BARREL.north().below()).is(Blocks.STONE),"blocked approach");
            var block=Frontier.MILK_VAT.get();
            require(level.setBlockAndUpdate(BARREL,block.defaultBlockState()),"tap");
            block.setPlacedBy(level,BARREL,level.getBlockState(BARREL),owner,Frontier.MILK_VAT_ITEM.get().getDefaultInstance());
            tap=(MilkVat)level.getBlockEntity(BARREL);
            serial=tap.identity();
            require(tap.owner().equals(OWNER) && !LandBook.NONE.equals(serial),"unbound tap");
            for (var p:BlockPos.betweenClosed(BARREL,CORNER)) {
                if (!p.equals(BARREL)) require(level.setBlockAndUpdate(p.immutable(),Frontier.MILK_VAT_SECTION.get().defaultBlockState()),
                        "vat section "+p);
            }
        }

        static void card(int amount) throws Exception {
            require(level.getBlockEntity(BARREL)==tap && tap.owner().equals(OWNER) && serial.equals(tap.identity())
                    && tap.capacity()==60000 && tap.sections().size()==12 && tap.tank().getTankCapacity(0)==60000
                    && milk()==amount,"vat geometry or contents");
            var row=selection(list(),"Barrels",BARREL.asLong());
            require(row.getInt("Capacity")==60000 && row.getInt("Milk")==amount && LandBook.milkRoom(row)
                    && row.getInt("Species")== (amount==0?-1:0) && row.getString("Reason").isBlank(),"vat card "+row);
        }

        static void signedDestination(CompoundTag row) {
            require(row.getLong("Receiver")==BARREL.asLong() && row.getInt("Capacity")==60000
                    && row.getLong("Low")==BARREL.asLong() && serial.equals(row.getUUID("Tap")),"wrong vat "+row);
        }

        static void remove(int retained) throws Exception {
            require(level.getBlockState(CORNER).is(Frontier.MILK_VAT_SECTION.get()) && level.removeBlock(CORNER,false)
                    && tap.sections().isEmpty() && tap.capacity()==0 && milk()==retained,"invalid shell accepted");
        }

        static void repair(int retained) throws Exception {
            require(level.isEmptyBlock(CORNER) && level.setBlockAndUpdate(CORNER,Frontier.MILK_VAT_SECTION.get().defaultBlockState()),
                    "section repair");
            card(retained);
        }

        static void damageBeforeApproval(LandBook.Request quote) throws Exception {
            card(0);
            var cost=book.page(quote,true);
            signedDestination(cost);
            var stale=LandBook.penApproval(quote,cost);
            require(stale!=null,"missing vat signature");
            remove(0);
            // Do not open the list until after the attempted approval: that would itself invalidate the signature.
            book.page(stale,false);
            book.page(quote,false);
            var page=list();
            require(page.getList("Pens",Tag.TAG_COMPOUND).isEmpty() && ItemStack.matches(chest(WORK).getItem(0),original),
                    "damaged vat signed");
            for (var entry:page.getList("Barrels",Tag.TAG_COMPOUND))
                require(((CompoundTag)entry).getLong("Pos")!=BARREL.asLong(),"damaged vat listed");
            repair(0);
            book.page(stale,false);
            System.out.println(LOG+"vat tap="+serial+" capacity=60000 broken=blocked repaired=empty");
        }
    }

    private static int milk() throws Exception {
        var tank=vat?Vat.tap.tank():(IFluidHandler)read(level.getBlockEntity(BARREL),"getInventory");
        var fluid=tank.getFluidInTank(0);
        require(fluid.isEmpty() || BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString().equals("minecraft:milk"),
                "unexpected liquid "+fluid);
        return fluid.getAmount();
    }
    private static void bucket(ItemStack bucket,boolean filled) {
        require(bucket.getCount()==1 && bucket.is(original.getItem()) && bucket.getHoverName().equals(original.getHoverName()),
                "wrong bucket "+bucket);
        var tank=bucket.getCapability(Capabilities.FluidHandler.ITEM);
        require(tank!=null && tank.getTanks()==1,"bucket tank");
        var fluid=tank.getFluidInTank(0);
        require(filled?fluid.getAmount()==1000 && BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString().equals("minecraft:milk")
                :fluid.isEmpty(),"bucket content "+fluid);
    }
    private static CompoundTag list() throws Exception {
        var result=book.page(LandBook.dairyList(MENU,CORE),true);
        require(result.getString("Phase").equals(DairyJob.get(level).phase().name())
                && !result.getString("Status").isBlank(),"status "+result);
        return result;
    }
    private static CompoundTag selection(CompoundTag data,String key,long pos) {
        for (var entry:data.getList(key,Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            if (row.getLong(key.equals("Workers")?"Work":"Pos")==pos) return row;
        }
        throw new AssertionError("unlisted "+key+" "+data);
    }
    private static void blockedDismissal() {
        try {
            SettlementService.dismiss(context(),hired[0]);
            throw new AssertionError("active dairy worker dismissed");
        } catch (IllegalStateException denied) {
            require(denied.getMessage().contains("ведра") && context().town().municipal(hired[0],vacancies[0]),
                    "unexpected dismissal refusal "+denied);
        }
    }
    private static CompoundTag penRow() throws Exception {
        var rows=list().getList("Pens",Tag.TAG_COMPOUND);
        var row=rows.getCompound(0);
        require(rows.size()==1 && pen.equals(row.getUUID("Pen")) && hired[0].equals(row.getUUID("Worker")),"pen "+rows);
        return row;
    }
    private static void enroll() throws Exception {
        var q=LandBook.penQuote(MENU,A,B,hired[0],BARREL);
        if (vat) Vat.damageBeforeApproval(q);
        var invalid=LandBook.penApproval(q,book.page(q,true));
        book.page(new LandBook.Request(MENU,PEN_ASSIGN,BARREL,A,B.west(),hired[0],invalid.revision(),0),false);
        book.page(invalid,false);
        var cost=book.page(q,true);
        require(cost.getInt("Cows")==0 && cost.getInt("Ready")==0 && LandBook.penResult(q,cost,false),"empty pen "+cost);
        var signed=LandBook.penApproval(q,cost);
        var result=book.page(signed,true);
        require(LandBook.penResult(q,result,true),"approval "+result);
        if (vat) { Vat.signedDestination(cost); Vat.signedDestination(result); }
        pen=result.getUUID("Pen");
        book.page(signed,false);
        book.page(q,false);
        require(penRow().getInt("Cows")==0,"unexpected animal");
    }
    private static void assign() throws Exception {
        if (vat) Vat.place();
        else level.setBlock(BARREL,BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:wood/barrel/oak"))
                .orElseThrow().defaultBlockState(),3);
        require(milk()==0 && DairyJob.get(level).phase()==DairyJob.Phase.FREE,"nonempty dairy");
        require(!selection(list(),"Workers",WORK.asLong()).getString("Reason").isBlank(),"missing bucket ignored");
        original=item("tfc:wooden_bucket");
        original.set(DataComponents.CUSTOM_NAME,Component.literal("T18-32"));
        chest(WORK).setItem(0,original.copy());
        enroll();
        prepareCowAccess();
        if (automatic) {
            calf=cow;
            var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            set("setBirthTick",long.class,(long)read(clock,"getTicks"));
            require(read(calf,"getAgeType").toString().equals("CHILD"),"expected calf");
            prepareCowAccess();
            outsider=cow;
            outsider.setPos(Vec3.atBottomCenterOf(COW.east(4)));
            var row=penRow();
            require(row.getInt("Cows")==1 && row.getInt("Ready")==0,"outside or child counted ready "+row);
            book.page(LandBook.dairyQuote(MENU,CORE,WORK,outsider.getUUID(),BARREL),false);
            npc=level.getEntity(hired[0]);
            last=npc.position();
            until=ticks+160;
            return;
        }
        var available=list();
        var person=selection(available,"Workers",WORK.asLong());
        var animal=selection(available,"Animals",COW.asLong());
        var barrel=selection(available,"Barrels",BARREL.asLong());
        require(person.getUUID("Id").equals(hired[0]) && person.getString("Reason").isBlank()
                && animal.getUUID("Id").equals(cow.getUUID()) && animal.getString("Reason").isBlank()
                && barrel.getInt("Milk")==0 && barrel.getString("Reason").isBlank(),"eligibility "+available);
        var quote=LandBook.dairyQuote(MENU,CORE,WORK,cow.getUUID(),BARREL);
        var stale=LandBook.dairyApproval(quote,book.page(quote,true));
        chest(WORK).setItem(0,item("tfc:wooden_bucket"));
        book.page(stale,false);
        chest(WORK).setItem(0,original.copy());
        book.page(stale,false);
        var tampered=LandBook.dairyApproval(quote,book.page(quote,true));
        book.page(new LandBook.Request(MENU,DAIRY_ASSIGN,CORE,WORK,BARREL,hired[0],tampered.revision(),0),false);
        book.page(tampered,false);
        var cost=book.page(quote,true);
        require(LandBook.dairyResult(quote,cost,false) && cost.getInt("Milk")==0 && cost.getUUID("Worker").equals(hired[0])
                && cost.getString("Estimate").contains("1000") && DairyJob.get(level).phase()==DairyJob.Phase.FREE
                && ItemStack.matches(chest(WORK).getItem(0),original) && milk()==0
                && (int)read(cow,"getUses")==0,"preview changed world "+cost);
        var sign=LandBook.dairyApproval(quote,cost);
        var receipt=book.page(sign,true);
        require(LandBook.dairyResult(quote,receipt,true),"assignment "+receipt);
        order=receipt.getUUID("Order");
        book.page(sign,false);
        book.page(quote,false);
        blockedDismissal();
        npc=level.getEntity(hired[0]);
        last=npc.position();
        require(DairyJob.get(level).phase()==DairyJob.Phase.PICKUP && ItemStack.matches(chest(WORK).getItem(0),original)
                && milk()==0 && order.equals(list().getUUID("Order")),"early transfer");
        System.out.println(LOG+"signed bucketSwap=blocked animalSwap=blocked replay=blocked dismissal=blocked");
    }
    private static void observe() throws Exception {
        var job=DairyJob.get(level);
        require(level.getEntity(hired[0])==npc && level.getEntity(cow.getUUID())==cow && job.worker().equals(hired[0])
                && job.animal().equals(cow.getUUID()),"endpoint replaced");
        distance+=npc.position().distanceTo(last);
        last=npc.position();
        var phase=job.phase();
        if (phase==previous) return;
        var status=list();
        require(order.equals(status.getUUID("Order")),"order changed "+status);
        System.out.println(LOG+"phase="+phase+" status="+status.getString("Status")+" npc="+last);
        var slot=chest(WORK).getItem(0);
        switch (phase) {
            case PICKUP -> require(previous==null && job.cargo().isEmpty() && ItemStack.matches(slot,original),"pickup");
            case MILK -> {
                require(previous==DairyJob.Phase.PICKUP && slot.isEmpty() && milk()==0 && (int)read(cow,"getUses")==0
                        && last.distanceToSqr(Vec3.atCenterOf(WORK))<=9,"bucket pickup");
                bucket(job.cargo(),false);
                blockedDismissal();
            }
            case POUR -> {
                require(previous==DairyJob.Phase.MILK && slot.isEmpty() && milk()==0 && (int)read(cow,"getUses")==1
                        && npc.distanceToSqr(cow)<9,"cow visit");
                bucket(job.cargo(),true);
                blockedDismissal();
            }
            case RETURN -> {
                require(previous==DairyJob.Phase.POUR && slot.isEmpty() && milk()==1000
                        && last.distanceToSqr(Vec3.atCenterOf(BARREL))<=9,"barrel visit");
                bucket(job.cargo(),false);
                blockedDismissal();
            }
            case DONE -> {
                require(previous==DairyJob.Phase.RETURN && job.cargo().isEmpty() && milk()==1000 && (int)read(cow,"getUses")==1
                        && last.distanceToSqr(Vec3.atCenterOf(WORK))<=9 && distance>10
                        && !selection(status,"Animals",COW.asLong()).getString("Reason").isBlank(),"delivery "+status);
                bucket(slot,false);
                result="PASS staff=3 signature=blocked replay=blocked dismissal=blocked bucket=returned milk=1000 uses=1 walk="+distance;
            }
            default -> throw new AssertionError("unexpected dairy phase "+phase);
        }
        previous=phase;
    }

    /** Advance only the test animal's age, never the job or the worker. */
    private static void herd() throws Exception {
        var job=DairyJob.get(level);
        var phase=job.phase();
        distance+=npc.position().distanceTo(last);
        last=npc.position();
        if (phase!=previous) {
            System.out.println(LOG+"herd stage="+stage+" phase="+phase+" ticks="+ticks+" milk="+milk());
            previous=phase;
        }
        int first=(int)read(calf,"getUses"),second=(int)read(outsider,"getUses");
        require(first>=0 && first<=1 && second>=0 && second<=1,"duplicate uses");
        if (stage<3) require(second==0,"milked outside");
        if (stage==0) {
            require(phase==DairyJob.Phase.FREE && first==0 && milk()==0,"premature pickup");
            if (ticks<until) return;
            cow=calf;
            var clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            set("setBirthTick",long.class,(long)read(clock,"getTicks")-10000000);
            require(read(cow,"getAgeType").toString().equals("ADULT") && penRow().getInt("Ready")==1,"missed maturity");
            stage=1;
        } else if (stage==1 && phase==DairyJob.Phase.MILK) {
            require(job.animal().equals(calf.getUUID()) && milk()==0 && first==0,"wrong target");
            bucket(job.cargo(),false);
            calf.setPos(Vec3.atBottomCenterOf(COW.west(4)));
            stage=2;
        } else if (stage==2) {
            require(first==0 && milk()==0,"milked after exit");
            if (phase!=DairyJob.Phase.DONE) return;
            bucket(chest(WORK).getItem(0),false);
            calf.setPos(Vec3.atBottomCenterOf(COW));
            stage=3;
        } else if (stage==3 && phase==DairyJob.Phase.POUR) {
            require(first==1 && second==0 && job.animal().equals(calf.getUUID()),"wrong first milk");
            bucket(job.cargo(),true);
            calf.setPos(Vec3.atBottomCenterOf(COW.west(4)));
            stage=4;
        } else if (stage==4 && phase==DairyJob.Phase.DONE) {
            require(first==1 && second==0 && milk()==1000,"first delivery");
            bucket(chest(WORK).getItem(0),false);
            outsider.setPos(Vec3.atBottomCenterOf(COW.south()));
            require(penRow().getInt("Ready")==1,"late arrival");
            if (vat) {
                Vat.card(1000);
                Vat.remove(1000);
                until=ticks+160;
                stage=8;
            } else stage=5;
        } else if (stage==8) {
            require(phase==DairyJob.Phase.DONE && second==0 && milk()==1000 && job.cargo().isEmpty(),
                    "dispatched for damaged vat");
            if (ticks<until) return;
            bucket(chest(WORK).getItem(0),false);
            Vat.repair(1000);
            Vat.signedDestination(penRow());
            System.out.println(LOG+"vat repaired=1000 assigned=true waiting=160");
            stage=5;
        } else if (stage==5 && phase==DairyJob.Phase.POUR) {
            require(second==1 && job.animal().equals(outsider.getUUID()),"wrong new arrival");
            var row=penRow();
            var stop=LandBook.penStop(MENU,row);
            var receipt=book.page(stop,true);
            require(LandBook.penStopped(stop,row,receipt),"stop "+receipt);
            book.page(stop,false);
            stage=6;
        } else if (stage==6 && phase==DairyJob.Phase.DONE) {
            require(first==1 && second==1 && milk()==2000 && distance>20 && job.cargo().isEmpty(),"second delivery");
            bucket(chest(WORK).getItem(0),false);
            prepareCowAccess();
            require(list().getList("Pens",Tag.TAG_COMPOUND).isEmpty(),"stop failed");
            until=ticks+160;
            stage=7;
        } else if (stage==7) {
            require(phase==DairyJob.Phase.DONE && milk()==2000 && (int)read(cow,"getUses")==0,"work after stop");
            if (ticks>=until && vat) {
                Vat.card(2000);
                bucket(chest(WORK).getItem(0),false);
                result="PASS vat=auto capacity=60000 broken=blocked restored=true stop=blocked milk=2000 uses=2 walk="+distance;
            } else if (ticks>=until) result="PASS herd=auto calf=grew outside=skipped exit=returned newcomer=milked stop=blocked milk=2000 uses=2 walk="+distance;
        }
    }

    /** One real worker. Only the initial age, availability and position of the animals are fixtures. */
    private static final class Mixed {
        static final String[] ANIMALS={"tfc:cow","tfc:goat","tfc:yak"};
        static final String[] PRODUCTS={"minecraft:milk","firmalife:goat_milk","firmalife:yak_milk"};
        static final int[] COOLDOWN={24000,72000,23500};
        static final BlockPos[] STALLS={COW,COW.offset(2,0,-2),COW.offset(-2,0,2)};
        static final BlockPos[] TANKS={BASE.offset(14,0,7),BASE.offset(17,0,7),BASE.offset(20,0,7)};
        static final Entity[] animals=new Entity[3];
        static final UUID[] pens=new UUID[3],orders=new UUID[3];
        static final boolean[] used=new boolean[3],poured=new boolean[3];
        static Object clock;
        static int visits;
        static boolean goatAssigned,stopped;

        static long now() throws Exception {return (long)read(clock,"getTicks");}

        static Entity spawn(int i) throws Exception {
            var animal=BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse(ANIMALS[i])).orElseThrow().create(level);
            animal.setPos(Vec3.atBottomCenterOf(STALLS[i]));
            ((Mob)animal).setNoAi(true);
            ((Mob)animal).setPersistenceRequired();
            require(level.addFreshEntity(animal),"spawn "+ANIMALS[i]);
            var type=animal.getClass();
            var gender=read(animal,"getGender").getClass();
            type.getMethod("setGender",gender).invoke(animal,gender.getField("FEMALE").get(null));
            type.getMethod("setOldTick",long.class).invoke(animal,-1L);
            type.getMethod("setBirthTick",long.class).invoke(animal,now()-10000000);
            type.getMethod("setProducedTick",long.class).invoke(animal,now()-COOLDOWN[i]);
            type.getMethod("setFamiliarity",float.class).invoke(animal,0.3f);
            require((boolean)read(animal,"isReadyForAnimalProduct") && (int)read(animal,"getUses")==0,
                    "not ready "+ANIMALS[i]);
            return animal;
        }

        static LandBook.Request request(LandBook.Action action,int species,long signature) {
            return new LandBook.Request(MENU,action,TANKS[species],A,B,hired[0],signature,species);
        }

        static void bound(CompoundTag row,int i) {
            require(row.contains("Species",Tag.TAG_INT) && row.getInt("Species")==i
                    && row.getUUID("Worker").equals(hired[0]) && row.getLong("Work")==WORK.asLong()
                    && row.getLong("Receiver")==TANKS[i].asLong() && row.getLong("First")==A.asLong()
                    && row.getLong("Last")==B.asLong() && row.getInt("Cows")==1,"mixed binding "+row);
        }

        static void sign(int i) throws Exception {
            var estimate=book.page(request(PEN_QUOTE,i,0),true);
            bound(estimate,i);
            require(estimate.getInt("Ready")==1 && !estimate.hasUUID("Pen") && estimate.getLong("Signature")!=0,
                    "fresh quote "+estimate);
            var approve=request(PEN_ASSIGN,i,estimate.getLong("Signature"));
            var receipt=book.page(approve,true);
            bound(receipt,i);
            pens[i]=receipt.getUUID("Pen");
            book.page(approve,false);
        }

        static CompoundTag pen(int species,int count) throws Exception {
            var rows=list().getList("Pens",Tag.TAG_COMPOUND);
            require(rows.size()==count,"pen count "+rows);
            for (var entry:rows) {
                var row=(CompoundTag)entry;
                if (!row.getUUID("Pen").equals(pens[species])) continue;
                bound(row,species);
                require(row.getInt("Ready")== (used[species]?0:1),"readiness "+row);
                return row;
            }
            throw new AssertionError("missing pen "+species+" "+rows);
        }

        static void stop(int i,int count) throws Exception {
            var row=pen(i,count);
            var stop=request(PEN_STOP,i,row.getLong("StopSignature"));
            var receipt=book.page(stop,true);
            bound(receipt,i);
            require(receipt.getUUID("Pen").equals(pens[i]),"stopped other species");
            book.page(stop,false);
        }

        static void prepare() throws Exception {
            clock=Class.forName("net.dries007.tfc.util.calendar.Calendars").getField("SERVER").get(null);
            clock.getClass().getMethod("setPlayersLoggedOn",boolean.class).invoke(clock,true);
            var barrel=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("tfc:wood/barrel/oak")).orElseThrow();
            for (int i=0;i<3;i++) {
                var pos=TANKS[i];
                for (var p:new BlockPos[]{pos,pos.north(),STALLS[i],STALLS[i].north()})
                    require(level.isEmptyBlock(p) && level.isEmptyBlock(p.above()) && level.getBlockState(p.below()).is(Blocks.STONE),
                            "blocked position "+p);
                require(level.setBlock(pos,barrel.defaultBlockState(),3),"barrel "+pos);
                animals[i]=spawn(i);
            }
            original=item("tfc:wooden_bucket");
            original.set(DataComponents.CUSTOM_NAME,Component.literal("T18-mixed"));
            chest(WORK).setItem(0,original.copy());
            // A valid unsigned quote for a goat cannot be switched to another species.
            var quote=book.page(request(PEN_QUOTE,1,0),true);
            long nonce=quote.getLong("Signature");
            require(nonce!=0,"goat quote");
            book.page(new LandBook.Request(MENU,PEN_ASSIGN,TANKS[1],A,B,hired[0],nonce,2),false);
            book.page(request(PEN_ASSIGN,1,nonce),false);
            sign(0);
            book.page(new LandBook.Request(MENU,PEN_QUOTE,TANKS[0],A,B,hired[0],0,1),false);
            book.page(new LandBook.Request(MENU,PEN_QUOTE,TANKS[1],A,B.west(),hired[0],0,1),false);
            sign(2);
            pen(0,2);
            pen(2,2);
            require(list().getList("Animals",Tag.TAG_COMPOUND).size()==2,"unassigned goat in work list");
            require(DairyJob.get(level).phase()==DairyJob.Phase.FREE,"automatic job before work shift");
            npc=level.getEntity(hired[0]);
            last=npc.position();
            System.out.println(LOG+"mixed assigned=cow+yak goat=ready shared=blocked area=blocked signature=blocked");
        }

        static void content(IFluidHandler tank,int i,boolean full) {
            var liquid=tank.getFluidInTank(0);
            require(full ? liquid.getAmount()==1000 && liquid.getComponentsPatch().isEmpty()
                    && PRODUCTS[i].equals(BuiltInRegistries.FLUID.getKey(liquid.getFluid()).toString()) : liquid.isEmpty(),
                    "wrong liquid for "+ANIMALS[i]+" got "+liquid);
        }

        static void balance() throws Exception {
            for (int i=0;i<3;i++) {
                content((IFluidHandler)read(level.getBlockEntity(TANKS[i]),"getInventory"),i,poured[i]);
                var animal=animals[i];
                require(level.getEntity(animal.getUUID())==animal && (int)read(animal,"getUses")== (used[i]?1:0),
                        "uses or animal changed "+ANIMALS[i]);
                boolean ready=(boolean)read(animal,"isReadyForAnimalProduct");
                long left=(long)read(animal,"getProductsCooldown");
                long produced=(long)read(animal,"getProducedTick");
                require(used[i] ? !ready && left>0 && produced<=now() && now()-produced+left==COOLDOWN[i]
                        : ready && left==0,"cooldown "+ANIMALS[i]+" produced="+produced+" now="+now()+" left="+left);
            }
        }

        static void transition(DairyJob job) throws Exception {
            var phase=job.phase();
            var status=list();
            int i=visits==0?0:visits==1?2:1;
            require(visits<3 && (i!=1 || goatAssigned) && hired[0].equals(job.worker())
                    && animals[i].getUUID().equals(job.animal()) && status.getLong("Receiver")==TANKS[i].asLong(),
                    "mixed target "+status);
            var id=status.getUUID("Order");
            if (orders[i]==null) {
                for (var other:orders) require(!id.equals(other),"reused trip");
                orders[i]=id;
            }
            require(id.equals(orders[i]),"order changed "+status);
            var slot=chest(WORK).getItem(0);
            var cargo=job.cargo();
            switch (phase) {
                case PICKUP -> require((previous==DairyJob.Phase.DONE || previous==DairyJob.Phase.FREE)
                        && cargo.isEmpty() && ItemStack.matches(slot,original),"mixed pickup");
                case MILK -> {
                    // Dispatch and arrival at an adjacent work chest can share one routine tick.
                    require((previous==DairyJob.Phase.PICKUP || previous==DairyJob.Phase.FREE || previous==DairyJob.Phase.DONE)
                            && slot.isEmpty() && last.distanceToSqr(Vec3.atCenterOf(WORK))<=9,"mixed bucket");
                    bucket(cargo,false);
                }
                case POUR -> {
                    require(previous==DairyJob.Phase.MILK && slot.isEmpty() && !used[i] && cargo.getCount()==1
                            && cargo.is(original.getItem()) && cargo.getHoverName().equals(original.getHoverName())
                            && last.distanceToSqr(animals[i].getBoundingBox().getCenter())<=9,"mixed visit");
                    content(cargo.getCapability(Capabilities.FluidHandler.ITEM),i,true);
                    used[i]=true;
                    if (i==1) {
                        stop(1,3);
                        pen(0,2);
                        pen(2,2);
                        stopped=true;
                    }
                }
                case RETURN -> {
                    require(previous==DairyJob.Phase.POUR && slot.isEmpty() && !poured[i]
                            && last.distanceToSqr(Vec3.atCenterOf(TANKS[i]))<=9,"mixed pour");
                    bucket(cargo,false);
                    poured[i]=true;
                }
                case DONE -> {
                    require(previous==DairyJob.Phase.RETURN && cargo.isEmpty()
                            && last.distanceToSqr(Vec3.atCenterOf(WORK))<=9,"mixed return");
                    bucket(slot,false);
                    for (int j=0;j<3;j++) {
                        var row=selection(status,"Barrels",TANKS[j].asLong());
                        require(row.contains("Species",Tag.TAG_INT) && row.getInt("Species")== (poured[j]?j:-1)
                                && row.getInt("Milk")== (poured[j]?1000:0),"barrel card "+row);
                    }
                    visits++;
                    if (visits==2) until=ticks+160;
                    if (visits==3) {
                        require(stopped,"goat stop lost");
                        stop(0,2);
                        stop(2,1);
                        require(list().getList("Pens",Tag.TAG_COMPOUND).isEmpty(),"stop failed");
                        until=ticks+160;
                    }
                }
                default -> throw new AssertionError("mixed phase "+status);
            }
            System.out.println(LOG+"mixed animal="+ANIMALS[i]+" phase="+phase+" ticks="+ticks+" order="+id
                    +" cooldown="+read(animals[i],"getProductsCooldown")+" npc="+last);
        }

        static void tick() throws Exception {
            var job=DairyJob.get(level);
            require(npc==level.getEntity(hired[0]),"worker changed");
            distance+=npc.position().distanceTo(last);
            last=npc.position();
            if (previous!=job.phase()) {
                if (job.phase()!=DairyJob.Phase.FREE) transition(job);
                else require(previous==null,"lost order");
                previous=job.phase();
                balance();
            }
            if (job.phase()!=DairyJob.Phase.DONE || ticks<until) return;
            if (visits==2 && !goatAssigned) {
                balance();
                require(used[0] && used[2] && !used[1] && !poured[1],"missing goat receiver bypassed");
                sign(1);
                for (int i=0;i<3;i++) pen(i,3);
                goatAssigned=true;
                System.out.println(LOG+"mixed skipped=goat delayed=160 ticks="+ticks);
            } else if (visits==3) {
                balance();
                require(distance>50 && job.cargo().isEmpty() && list().getList("Pens",Tag.TAG_COMPOUND).isEmpty(),"after stop");
                bucket(chest(WORK).getItem(0),false);
                result="PASS mixed=cow+goat+yak skipped=goat later=goat milk=1000+1000+1000 uses=1+1+1"
                        +" cooldown=24000+72000+23500 shared=blocked area=blocked stop=all walk="+distance;
            }
        }
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        if (!"RUNNING".equals(result)) return;
        level=event.getServer().overworld();
        try {
            if (++ticks==1) {
                book=new NetworkBookF16(level,WORK);
                book.force();
            }
            if (ticks<90) return;
            if (ticks==90) setup();
            require(ticks<(mixed?6400:automatic?5200:milking?3200:2000),"timeout "+previous);
            if (!allHired) {
                if (ticks%10!=0 || !hire()) return;
                allHired=true;
                if (mixed) Mixed.prepare();
                else if (milking) assign();
                else result="PASS staff=3 signature=blocked replay=blocked cash=192";
            }
            if (mixed) Mixed.tick();
            else if (automatic) herd();
            else if (milking) observe();
        } catch (Throwable problem) {
            problem.printStackTrace();
            result="FAIL "+problem;
        }
        if (!"RUNNING".equals(result)) {
            if (owner!=null) level.players().remove(owner);
            if (book!=null) book.close();
            System.out.println(LOG+result+" ticks="+ticks);
        }
    }
}
