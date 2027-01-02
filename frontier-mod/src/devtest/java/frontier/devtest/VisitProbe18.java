package frontier.devtest;

import com.mojang.authlib.GameProfile;
import frontier.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static frontier.devtest.SupplyTest.require;

/** One disposable flat world. A test ticket is explicit, never count it as a Frontier chunk ticket. */
@EventBusSubscriber(modid="frontier_devtest")
public final class VisitProbe18 {
    private static final String LOG="FRONTIER VISIT18 ";
    private static final BlockPos SITE=new BlockPos(3202,200,3207), PRIVATE=SITE.south(4).below();
    private static final UUID OWNER=new UUID(1198,1);
    private static final int CHUNK=200;
    private static List<VisitorIdentity> expected=List.of();
    private static long unloaded=-1;

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var cmd=Commands.literal("frontier-visits18").requires(s->s.hasPermission(4));
        for (String action:List.of("load","baseline","six","check","release","away","absent","remove","retired","checkpoint","readback","carry","interrupt","recovered")) {
            cmd.then(Commands.literal(action).executes(c->{
                try {
                    var level=c.getSource().getLevel();
                    String line=LOG+action+" "+run(level,action)+" tick="+level.getGameTime();
                    System.out.println(line);
                    c.getSource().sendSuccess(()->Component.literal(line),false);
                    return 1;
                } catch (Exception | AssertionError | LinkageError error) {
                    error.printStackTrace();
                    String line="ASSERTFAIL "+LOG+action+" "+error;
                    System.out.println(line);
                    c.getSource().sendFailure(Component.literal(line));
                    return 0;
                }
            }));
        }
        event.getDispatcher().register(cmd);
    }

    private static FactoriaCoreBlockEntity core(ServerLevel level) {
        require(level.hasChunkAt(SITE),"site not loaded");
        var c=(FactoriaCoreBlockEntity)level.getBlockEntity(SITE);
        require(c!=null && c.isFormed() && OWNER.equals(c.owner()) && c.turnover()==200
                && c.marketZone()!=null,"profile or turnover changed");
        return c;
    }

    private static void build(ServerLevel level) {
        require(level.hasChunkAt(SITE) && level.isEmptyBlock(SITE) && level.players().isEmpty(),"new flat world only");
        level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        StandCalendar.set(level,1000);
        for (var p:BlockPos.betweenClosed(SITE.offset(-2,-2,-7),SITE.offset(13,-2,8)))
            level.setBlock(p,Blocks.STONE.defaultBlockState(),2);
        for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) {
            level.setBlock(SITE.offset(x,-1,z),Frontier.FACTORIA_FRAME.get().defaultBlockState(),2);
            level.setBlock(SITE.offset(x,1,z),Frontier.FACTORIA_ROOF.get().defaultBlockState(),2);
            if (x*z!=0) level.setBlock(SITE.offset(x,0,z),Frontier.FACTORIA_FRAME.get().defaultBlockState(),2);
        }
        level.setBlock(SITE,Frontier.FACTORIA_CORE.get().defaultBlockState(),3);
        var c=(FactoriaCoreBlockEntity)level.getBlockEntity(SITE);
        c.setOwnerOnPlacement(FakePlayerFactory.get(level,new GameProfile(OWNER,"VisitOwner")));
        c.setTurnover(200);
        c.setMarketZone(MarketZone.fromCorners(SITE.offset(3,-2,-5),SITE.offset(11,-2,5),SITE));
        c.setSchedule(level.getGameTime()+48000,level.getGameTime()+48000);
        level.setBlock(PRIVATE,Frontier.MARKET_STALL.get().defaultBlockState(),3);
        require(core(level).activeNpcs().isEmpty(),"baseline already populated");
    }

    private static void privateStall(ServerLevel level) {
        var s=level.getBlockState(PRIVATE);
        require(s.is(Frontier.MARKET_STALL.get()) && !s.getValue(MarketStallBlock.SYSTEM)
                && MarketStallRegistry.get(level).claimAt(PRIVATE)==null,"private stall changed");
    }

    private static void spawn(ServerLevel level) {
        var c=core(level);
        require(c.activeNpcs().isEmpty() && EasyNpcBridge.availability().available(),"six requires empty market");
        var player=FakePlayerFactory.get(level,new GameProfile(OWNER,"VisitOwner"));
        player.setPos(Vec3.atCenterOf(SITE.north(3)));
        require(level.players().isEmpty(),"unexpected player");
        level.players().add(player);
        try {
            long now=level.getGameTime();
            for (int i=0;i<6;i++) {
                c.setSchedule(i<3?now:now+48000,i<3?now+48000:now);
                VisitorLifecycle.tick(level,c);
                require(c.activeNpcs().size()==i+1,"visit "+i);
            }
            c.setSchedule(now+48000,now+48000);
            require(VisitorLifecycle.manualTrader(player,level,c)==VisitorLifecycle.ManualResult.LIMIT,"seventh visit");
        } finally { level.players().remove(player); }
    }

    private static void inventory(ServerLevel level,boolean live) { inventory(level,live,false); }

    private static void inventory(ServerLevel level,boolean live,boolean seeding) {
        var c=core(level);
        privateStall(level);
        var registry=MarketStallRegistry.get(level);
        require(level.players().isEmpty() && c.activeNpcs().size()==6 && registry.claimsForCore(SITE).size()==3,
                "unexpected guests, traders or players");
        var observed=new ArrayList<VisitorIdentity>();
        var witness=new StringBuilder();
        for (var npc:c.activeNpcs()) {
            var id=new VisitorIdentity(npc.uuid(),OWNER,level.dimension().location().toString(),SITE);
            var intent=VisitorRecoveryRegistry.get(level).get(id.npc());
            require(intent!=null && intent.id().equals(id) && !intent.retiring()
                    && java.util.Objects.equals(intent.stall(),npc.stallPos()),"invalid intent "+id);
            if (VisitorRules.isTrader(npc.role())) {
                var claim=registry.claimForNpc(id.npc());
                require(claim!=null && claim.owner().equals(OWNER) && claim.corePos().equals(SITE)
                        && claim.dimension().equals(id.dimension()) && claim.stallPos().equals(npc.stallPos())
                        && level.getBlockState(npc.stallPos()).getValue(MarketStallBlock.SYSTEM),"claim "+id);
            } else require(VisitorRules.isGuest(npc.role()) && npc.stallPos()==null,"role");
            if (live) {
                var found=EasyNpcBridge.find(id.npc(),level);
                require(found.ok() && found.handle()!=null && EasyNpcBridge.owned(id,level,found.handle())
                        && EasyNpcBridge.entity(found.handle())==level.getEntity(id.npc()),"marker "+id);
            }
            observed.add(id);
            witness.append(id.npc()).append('/').append(id.marker()).append('/').append(npc.role())
                    .append('/').append(npc.since()).append('/').append(npc.leaveAt()).append('/').append(npc.stallPos()).append(';');
            System.out.println(LOG+"id="+id.npc()+" marker="+id.marker()+" stall="+npc.stallPos()+" leave="+npc.leaveAt());
        }
        require(new HashSet<>(observed).size()==6 && (expected.isEmpty() || expected.equals(observed)),"changed cohort");
        String key="Visit18Identity";
        if (expected.isEmpty() && !c.getPersistentData().contains(key)) {
            require(live && seeding,"missing original witness");
            c.getPersistentData().putString(key,witness.toString());
            c.setChanged();
        }
        require(witness.toString().equals(c.getPersistentData().getString(key)),"roster diverged from original");
        expected=List.copyOf(observed);
        if (live) bodies(level,6);
    }

    private static void bodies(ServerLevel level,int count) {
        Set<UUID> ids=new HashSet<>();
        for (var entity:level.getAllEntities()) {
            if (entity.isAlive() && BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace().equals("easy_npc"))
                require(ids.add(entity.getUUID()) && expected.stream().anyMatch(id->id.npc().equals(entity.getUUID())),
                        "duplicate or unexpected NPC "+entity.getUUID());
        }
        require(ids.size()==count,"loaded NPC count "+ids.size());
    }

    private static final UUID PROCESS=UUID.randomUUID();
    private static final String PROOF="Visit18Checkpoint";

    private static String checkpoint(ServerLevel level) throws Exception {
        inventory(level,true);
        var c=core(level);
        require(!c.getPersistentData().contains(PROOF),"checkpoint already exists");
        var proof=new CompoundTag();
        proof.putUUID("Process",PROCESS);
        int i=0;
        for (var npc:c.activeNpcs()) {
            proof.putUUID("Npc"+i,npc.uuid());
            proof.putLong("Leave"+i,npc.leaveAt());
            if (npc.stallPos()!=null) proof.putLong("Stall"+i,npc.stallPos().asLong());
            i++;
        }
        require(proof.contains("Stall0"),"first visitor must be a trader");
        c.getPersistentData().put(PROOF,proof);
        c.setChanged();
        require(level.getServer().saveEverything(true,true,true),"flush failed");
        readBack(level,null);
        return "flushed=6 process="+PROCESS+" target="+proof.getUUID("Npc0");
    }

    // SavedData.save schedules IO on NeoForge 21.1.251. setDirty(false) is not a disk acknowledgement.
    private static void readBack(ServerLevel level,VisitorIdentity retiring) throws Exception {
        net.neoforged.neoforge.common.IOUtilities.waitUntilIOWorkerComplete();
        var path=level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/frontier_visitor_recovery.dat");
        var saved=NbtIo.readCompressed(path,NbtAccounter.create(8L<<20)).getCompound("data");
        var rows=saved.getList("Intents",net.minecraft.nbt.Tag.TAG_COMPOUND);
        require(expected.size()==6 && rows.size()==6,"expected six disk records, found "+rows.size());
        var copy=VisitorRecoveryRegistry.load(saved,level.registryAccess());
        var live=VisitorRecoveryRegistry.get(level);
        for (var id:expected) {
            var intent=copy.get(id.npc());
            require(intent!=null && intent.id().equals(id),"invalid identity on disk "+id.npc());
            require(intent.retiring()==id.equals(retiring),"retirement mismatch "+id.npc()+" disk="+intent.retiring());
            require(intent.equals(live.get(id.npc())),"different stall or live intent "+id.npc());
        }
        System.out.println(LOG+"disk rows=6 retiring="+(retiring==null?0:1)+" process="+PROCESS
                +" target="+(retiring==null?"none":retiring.npc()));
    }

    /** A normal test run may exercise the write and verify it, without arming a crash signal. */
    private static String retirement(ServerLevel level,boolean interrupt) throws Exception {
        require(Boolean.getBoolean("frontier.visit18.disposable")==interrupt && level==level.getServer().overworld(),
                "wrong disposable mode");
        inventory(level,true);
        var proof=core(level).getPersistentData().getCompound(PROOF);
        require(PROCESS.equals(proof.getUUID("Process")),"same checkpoint JVM required");
        var target=expected.getFirst();
        require(target.npc().equals(proof.getUUID("Npc0")),"target mismatch");
        var recovery=VisitorRecoveryRegistry.get(level);
        require(recovery.markRetiring(target),"retirement refused");
        level.getDataStorage().save();
        readBack(level,target);
        if (!interrupt) return "verified=6 retiring=1 target="+target.npc()+" process="+PROCESS;
        System.out.println(LOG+"CRASH_READY process="+PROCESS+" trader="+target.npc()+" marker="+target.marker());
        System.out.flush();
        Thread.sleep(8000);
        throw new IllegalStateException("missed crash window, do not accept a normal stop");
    }

    // Exercise normal right-click events, including Carry On's BreakEvent and placement callbacks.
    // Key state and the survival actor are server fixtures; this is not a network GUI test.
    private static boolean carryClick(net.minecraft.server.level.ServerPlayer player,BlockPos pos,
                                      net.minecraft.core.Direction side) throws Exception {
        var manager=Class.forName("tschipp.carryon.common.carry.CarryOnDataManager");
        var type=net.minecraft.world.entity.player.Player.class;
        var get=manager.getMethod("getCarryData",type);
        var data=get.invoke(null,player);
        data.getClass().getMethod("setKeyPressed",boolean.class).invoke(data,true);
        manager.getMethod("setCarryData",type,data.getClass()).invoke(null,player,data);
        // CarryOnDataManager stamps the input tick. PickupHandler rejects same-tick pickup.
        player.tickCount++;
        require(player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()
                && !player.isCreative() && !player.isSpectator(),"unexpected actor");
        var hit=new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(pos)
                .add(Vec3.atLowerCornerOf(side.getNormal()).scale(.5)),side,pos,false);
        player.gameMode.useItemOn(player,player.serverLevel(),player.getMainHandItem(),
                net.minecraft.world.InteractionHand.MAIN_HAND,hit);
        var after=get.invoke(null,player);
        return (boolean)after.getClass().getMethod("isCarrying").invoke(after);
    }

    private static String carry(ServerLevel level) throws Exception {
        inventory(level,true);
        var player=FakePlayerFactory.get(level,new GameProfile(new UUID(1198,2),"VisitOther"));
        var control=SITE.north(4).below();
        require(level.isEmptyBlock(control) && level.setBlockAndUpdate(control,Blocks.CHEST.defaultBlockState()),
                "control site");
        player.setPos(Vec3.atBottomCenterOf(control.east(2)));
        player.setShiftKeyDown(true);
        var up=net.minecraft.core.Direction.UP;
        require(carryClick(player,control,up) && level.isEmptyBlock(control),"pickup positive control");
        require(!carryClick(player,control.below(),up) && level.getBlockState(control).is(Blocks.CHEST),
                "placement positive control");
        System.out.println(LOG+"carry control=chest pickup=1 place=1");
        player.setPos(Vec3.atBottomCenterOf(SITE.north(2).below()));
        require(level.getBlockEntity(SITE) instanceof FactoriaCoreBlockEntity,"core lost before pickup");
        boolean taken=carryClick(player,SITE,net.minecraft.core.Direction.NORTH);
        System.out.println(LOG+"carry actor=foreign carrying="+taken+" source="+level.getBlockState(SITE)
                +" claims="+MarketStallRegistry.get(level).claimsForCore(SITE).size());
        privateStall(level);
        require(!taken && level.getBlockEntity(SITE) instanceof FactoriaCoreBlockEntity,
                "foreign pickup of active core");
        inventory(level,true);
        return "foreign=blocked private=kept roster=6";
    }

    private static String recovered(ServerLevel level) {
        var c=core(level);
        var proof=c.getPersistentData().getCompound(PROOF);
        require(!PROCESS.equals(proof.getUUID("Process")) && c.activeNpcs().size()==5
                && level.players().isEmpty() && EasyNpcBridge.availability().available(),"recovery cohort");
        var gone=proof.getUUID("Npc0");
        var registry=MarketStallRegistry.get(level);
        var recovery=VisitorRecoveryRegistry.get(level);
        require(recovery.get(gone)==null && registry.claimForNpc(gone)==null && level.getEntity(gone)==null
                && registry.claimsForCore(SITE).size()==2 && level.isEmptyBlock(BlockPos.of(proof.getLong("Stall0"))),
                "retirement incomplete");
        var remaining=new ArrayList<VisitorIdentity>();
        for (int i=1;i<6;i++) {
            var npc=c.activeNpcs().get(i-1);
            var id=new VisitorIdentity(npc.uuid(),OWNER,level.dimension().location().toString(),SITE);
            var intent=recovery.get(id.npc());
            var found=EasyNpcBridge.find(id.npc(),level);
            require(id.npc().equals(proof.getUUID("Npc"+i)) && npc.leaveAt()==proof.getLong("Leave"+i)
                    && intent!=null && !intent.retiring() && intent.id().equals(id)
                    && found.ok() && found.handle()!=null && EasyNpcBridge.owned(id,level,found.handle())
                    && EasyNpcBridge.entity(found.handle())==level.getEntity(id.npc()),"other visitor changed "+i);
            var claim=registry.claimForNpc(id.npc());
            if (proof.contains("Stall"+i)) {
                var pos=BlockPos.of(proof.getLong("Stall"+i));
                require(pos.equals(npc.stallPos()) && pos.equals(intent.stall()) && claim!=null && pos.equals(claim.stallPos())
                        && claim.owner().equals(OWNER) && claim.corePos().equals(SITE) && claim.dimension().equals(id.dimension())
                        && level.getBlockState(pos).getValue(MarketStallBlock.SYSTEM),"other stall changed");
            } else require(npc.stallPos()==null && intent.stall()==null && claim==null,"unexpected guest stall");
            remaining.add(id);
        }
        expected=List.copyOf(remaining);
        bodies(level,5);
        privateStall(level);
        return "removed="+gone+" kept=5 claims=2 private=kept process="+PROCESS;
    }

    private static String run(ServerLevel level,String action) throws Exception {
        switch (action) {
            case "checkpoint" -> { return checkpoint(level); }
            case "carry" -> { return carry(level); }
            case "readback" -> { return retirement(level,false); }
            case "interrupt" -> { return retirement(level,true); }
            case "recovered" -> { return recovered(level); }
            case "load" -> {
                require(level.setChunkForced(CHUNK,CHUNK,true),"ticket already held");
                return "fixtureTickets=1";
            }
            case "baseline" -> { build(level); privateStall(level); bodies(level,0); return "npc=0"; }
            case "six" -> {
                spawn(level);
                inventory(level,true,true);
                return "npc=6 traders=3 guests=3 claims=3 players=0";
            }
            case "check" -> require(EasyNpcBridge.availability().available(),"missing integrations");
            case "release" -> {
                inventory(level,true);
                require(level.setChunkForced(CHUNK,CHUNK,false),"ticket missing");
                unloaded=level.getGameTime();
                return "fixtureTickets=0";
            }
            case "away" -> {
                require(unloaded>=0 && level.getGameTime()-unloaded>=100 && !level.hasChunkAt(SITE)
                        && level.players().isEmpty() && expected.size()==6,"unload unconfirmed");
                for (var id:expected) {
                    var intent=VisitorRecoveryRegistry.get(level).get(id.npc());
                    require(intent!=null && intent.id().equals(id) && !intent.retiring(),"lost unloaded record");
                }
                bodies(level,0);
                return "unloaded=1 intents=6 players=0";
            }
            case "absent" -> {
                var gate=EasyNpcBridge.availability();
                require(!gate.available() && gate.reason().startsWith("missing_"),"missing profile only");
                inventory(level,false);
                return "held=6 reason="+gate.reason();
            }
            case "remove" -> {
                inventory(level,true);
                require(level.removeBlock(SITE,false),"core removal");
                for (var id:expected) require(VisitorRecoveryRegistry.get(level).get(id.npc()).retiring(),"not retiring");
                return "retiring=6";
            }
            case "retired" -> {
                require(expected.size()==6 && level.hasChunkAt(SITE) && level.isEmptyBlock(SITE)
                        && MarketStallRegistry.get(level).claimsForCore(SITE).isEmpty(),"unreleased market");
                for (var id:expected) require(VisitorRecoveryRegistry.get(level).get(id.npc())==null
                        && level.getEntity(id.npc())==null,"retained "+id.npc());
                bodies(level,0);
                privateStall(level);
                require(level.setChunkForced(CHUNK,CHUNK,false),"fixture ticket");
                return "released=6 private=kept";
            }
            default -> throw new IllegalArgumentException(action);
        }
        inventory(level,true);
        return "npc=6 traders=3 guests=3 claims=3 players=0";
    }
}
