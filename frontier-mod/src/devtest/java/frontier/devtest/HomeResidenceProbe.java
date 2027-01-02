package frontier.devtest;

import frontier.EasyNpcBridge;
import frontier.HomePlan;
import frontier.HomeRequest;
import frontier.HomeBook;
import net.minecraft.world.level.block.DoorBlock;
import frontier.HomeResidence;
import frontier.ResidentRoutineData;
import frontier.ResidentRoutinePolicy;
import frontier.SettlementPayroll;
import frontier.SettlementRoster;
import frontier.SettlementService;
import frontier.Territory;
import frontier.VisitorIdentity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import static frontier.ResidentRoutinePolicy.Activity.*;

/** Stand only. Never moves the NPC, invents an arrival or registers a second vacancy. */
public final class HomeResidenceProbe {
    private HomeResidenceProbe() {}

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError("HOME18 "+message);
    }

    private record Before(UUID npc,SettlementRoster.Vacancy vacancy,SettlementPayroll.Account account,long balance) {}
    private static Before before;

    private static CompoundTag image(SettlementService.Context c) {
        var tag=new CompoundTag();
        tag.put("Roster",c.roster().save(new CompoundTag(),c.level().registryAccess()));
        tag.put("Payroll",SettlementPayroll.get(c.level()).save(new CompoundTag(),c.level().registryAccess()));
        tag.putLong("Treasury",SettlementService.balance(c));
        return tag;
    }

    private static void denied(SettlementService.Context c,UUID booking,UUID npc,String reason) {
        var snapshot=image(c);
        try {
            HomeResidence.move(c.actor(),BlockPos.of(c.town().core()),booking,npc);
            throw new AssertionError("HOME18 unexpected admission "+reason);
        } catch (IllegalArgumentException|IllegalStateException ex) {
            check(ex.getMessage()!=null && ex.getMessage().startsWith(reason),"wrong denial "+ex);
        }
        check(image(c).equals(snapshot),"changed on denial "+reason);
        System.out.println("FRONTIER HOME18 refusal "+reason+" unchanged=true");
    }

    private static void obstruct(SettlementService.Context c,UUID id,UUID npc,BlockPos p,BlockState obstruction,String reason) {
        var level=c.level();
        var original=level.getBlockState(p);
        check(level.setBlock(p,obstruction,Block.UPDATE_CLIENTS),"cannot obstruct "+p);
        try {
            denied(c,id,npc,reason);
        } finally {
            level.setBlock(p,original,Block.UPDATE_CLIENTS);
        }
    }

    static void closedRoom(SettlementService.Context c,HomePlan plan,Runnable action) {
        var l=c.level();
        var lower=l.getBlockState(plan.door());
        var upper=l.getBlockState(plan.door().above());
        check(lower.getValue(DoorBlock.OPEN) && upper.getValue(DoorBlock.OPEN),"door already shut");
        var snapshot=image(c);
        try {
            l.setBlock(plan.door(),lower.setValue(DoorBlock.OPEN,false),Block.UPDATE_CLIENTS);
            l.setBlock(plan.door().above(),upper.setValue(DoorBlock.OPEN,false),Block.UPDATE_CLIENTS);
            action.run();
            throw new AssertionError("HOME18 admitted to a closed room");
        } catch (IllegalArgumentException|IllegalStateException ex) {
            check(ex.getMessage()!=null && ex.getMessage().startsWith("Откройте дверь"),"wrong denial "+ex);
        } finally {
            l.setBlock(plan.door(),lower,Block.UPDATE_CLIENTS);
            l.setBlock(plan.door().above(),upper,Block.UPDATE_CLIENTS);
        }
        check(image(c).equals(snapshot) && plan.complete(l),"changed on closed room refusal");
    }

    /** In one server action, immediately before the successful move from the book. */
    public static void refusals(ServerPlayer actor,BlockPos core,UUID booking,UUID npc) {
        var c=SettlementService.context(actor,core,true);
        var plan=Territory.get(c.level()).home(booking);
        var v=c.town().vacancy(c.town().resident(npc).vacancy());
        check(plan.complete(c.level()) && v.bed()!=plan.head().asLong(),"fixture already occupied or incomplete");
        before=new Before(npc,v,SettlementPayroll.get(c.level()).account(npc),SettlementService.balance(c));
        obstruct(c,booking,npc,plan.entry(),Blocks.GLASS.defaultBlockState(),"Откройте дверь и освободите вход");
        obstruct(c,booking,npc,plan.head(),c.level().getBlockState(plan.head()).setValue(BedBlock.OCCUPIED,true),
                "На койке сейчас спят");
        check(plan.complete(c.level()),"fixture not restored");
    }

    /** Both barriers appear after the owner has read an otherwise valid move offer. */
    static void changedRoute(ServerPlayer actor,BlockPos core,UUID booking,HomeRequest draft,BlockPos work) {
        var c=SettlementService.context(actor,core,true);
        var plan=Territory.get(c.level()).home(booking);
        var l=c.level();
        var barrier=new java.util.LinkedHashMap<BlockPos,BlockState>();
        for (var p:java.util.List.of(plan.door(),plan.door().above()))
            barrier.put(p,l.getBlockState(p).setValue(DoorBlock.OPEN,false));
        changed(c,draft,barrier,"Откройте дверь и освободите вход");
        barrier.clear();
        // A two-block drop from the outer step. All four cells adjacent to the bench stay clear.
        for (int x=-2;x<=2;x++) for (int z=-2;z<=2;z++) if (Math.max(Math.abs(x),Math.abs(z))==2)
            for (int y=0;y<2;y++) barrier.put(work.offset(x,y,z),Blocks.STONE.defaultBlockState());
        for (int z=-2;z<=2;z++) barrier.put(work.offset(3,0,z),Blocks.STONE.defaultBlockState());
        for (var p:barrier.keySet()) check(l.isEmptyBlock(p),"obstruction fixture occupied "+p);
        changed(c,draft,barrier,"Нет обратного пути от работы до койки");
        check(plan.complete(l),"changed room");
        System.out.println("FRONTIER HOME18 ACCESS PASS closed=denied outbound=clear return=denied stale=denied");
    }

    private static void changed(SettlementService.Context c,HomeRequest draft,
                                java.util.Map<BlockPos,BlockState> barrier,String reason) {
        var l=c.level();
        var initial=image(c);
        var old=Home18.offer(draft,HomeRequest.Action.MOVE);
        var restore=new java.util.LinkedHashMap<BlockPos,BlockState>();
        // Changing one door half can update its partner before the next write.
        barrier.keySet().forEach(p->restore.put(p,l.getBlockState(p)));
        try {
            barrier.forEach((p,state)->l.setBlock(p,state,Block.UPDATE_CLIENTS));
            barrier.forEach((p,state)->check(l.getBlockState(p).equals(state),"barrier "+p));
            var rejected=HomeBook.page(c.actor(),old);
            check(!rejected.getBoolean("Success") && rejected.getString("Error").startsWith(reason),"wrong denial "+rejected);
            var view=Home18.page(draft);
            check(!view.contains("Signature") && view.getString("Status").contains(reason),"blocked card "+view);
        } finally {
            restore.forEach((p,state)->l.setBlock(p,state,Block.UPDATE_CLIENTS));
            restore.forEach((p,state)->check(l.getBlockState(p).equals(state),"restore barrier "+p));
        }
        check(!HomeBook.page(c.actor(),old).getBoolean("Success") && initial.equals(image(c)),"stale move or changed ledger");
    }

    private static UUID ownerAt(SettlementService.Context c,UUID booking,UUID npc) {
        var town=c.town();
        var land=Territory.get(c.level());
        var plan=land.home(booking);
        var p=land.parcel(booking);
        check(p.town().equals(town.id()) && p.owner().equals(town.owner()) && p.state()==Territory.State.ACTIVE,
                "parcel wrong or inactive");
        check(npc.equals(HomeResidence.occupant(town,plan.head())) && !town.freeHome(plan.head().asLong()),"bed claim");
        var r=town.resident(npc);
        check(r!=null && r.phase()==SettlementRoster.Phase.HIRED && r.missingSince()==-1,"lost hire");
        var account=SettlementPayroll.get(c.level()).account(npc);
        check(account!=null && account.core()==town.core() && account.status()==SettlementPayroll.Status.OPEN
                && account.reason()==SettlementPayroll.Reason.NONE,"contract changed");
        return r.vacancy();
    }

    private static Mob real(SettlementService.Context c,UUID npc,HomePlan plan) {
        var id=new VisitorIdentity(npc,c.town().owner(),c.level().dimension().location().toString(),BlockPos.of(c.town().core()));
        var found=EasyNpcBridge.find(npc,c.level());
        check(found.ok() && found.handle()!=null && EasyNpcBridge.owned(id,c.level(),found.handle()),"owner marker");
        var entity=EasyNpcBridge.entity(found.handle());
        check(entity instanceof Mob && entity.isAlive() && entity==c.level().getEntity(npc),"missing actual worker");
        try {
            String prefix="de.markusbordihn.easynpc.entity.easynpc.";
            var nav=Class.forName(prefix+"EasyNPC").getMethod("getEasyNPCNavigationData").invoke(found.handle().raw());
            var home=Class.forName(prefix+"data.NavigationDataCapable").getMethod("getHomePosition").invoke(nav);
            check(plan.room().equals(home),"Easy NPC home "+home+" expected "+plan.room());
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError("HOME18 Easy NPC navigation",ex);
        }
        return (Mob)entity;
    }

    /** In the same action after the move, or again after a normal world reload. */
    public static void assigned(ServerPlayer actor,BlockPos core,UUID booking,UUID npc,UUID otherNpc) {
        var c=SettlementService.context(actor,core,true);
        var plan=Territory.get(c.level()).home(booking);
        var job=ownerAt(c,booking,npc);
        check(plan.complete(c.level()) && !npc.equals(otherNpc),"invalid room or second worker");
        real(c,npc,plan);
        if (before!=null) {
            check(npc.equals(before.npc()) && job.equals(before.vacancy().id()) && c.town().freeHome(before.vacancy().bed())
                    && before.vacancy().work()==c.town().vacancy(job).work(),"old reservation or contract");
            check(before.account().equals(SettlementPayroll.get(c.level()).account(npc))
                    && before.balance()==SettlementService.balance(c),"move incurred a charge");
            before=null;
        }
        denied(c,booking,otherNpc,"Койка уже занята");
        var snapshot=image(c);
        HomeResidence.move(actor,core,booking,npc);
        check(image(c).equals(snapshot),"duplicate move altered roster or money");
        System.out.println("FRONTIER HOME18 assigned npc="+npc+" vacancy="+job+" head="+plan.head().toShortString()
                +" treasury="+SettlementService.balance(c)+" replay=true");
    }

    /** Two inhabited houses before or after a restart. Construction receipts belong to the builder, not the tenant. */
    public static void pair(ServerPlayer actor,BlockPos core,UUID first,UUID firstNpc,UUID second,UUID secondNpc) {
        var c=SettlementService.context(actor,core,true);
        var land=Territory.get(c.level());
        var a=land.home(first);
        var b=land.home(second);
        var jobA=ownerAt(c,first,firstNpc);
        var jobB=ownerAt(c,second,secondNpc);
        check(!first.equals(second) && !firstNpc.equals(secondNpc) && !jobA.equals(jobB)
                && !a.head().equals(b.head()) && !a.room().equals(b.room())
                && c.town().vacancy(jobA).work()!=c.town().vacancy(jobB).work(),"two distinct households");
        check(a.complete(c.level()) && b.complete(c.level()) && real(c,firstNpc,a)!=real(c,secondNpc,b),"two live residents");
        var free=HomeResidence.freeBeds(c);
        check(!free.contains(a.head()) && !free.contains(b.head()),"assigned bed listed as free");
        var saved=image(c);
        var roster=SettlementRoster.load(saved.getCompound("Roster").copy(),c.level().registryAccess());
        var pay=SettlementPayroll.load(saved.getCompound("Payroll").copy(),c.level().registryAccess());
        var town=roster.town(c.town().id());
        check(!roster.quarantined() && !pay.quarantined() && town!=null && town.municipal(firstNpc,jobA)
                && town.municipal(secondNpc,jobB),"NBT changed appointments");
        for (var npc:java.util.List.of(firstNpc,secondNpc)) {
            check(c.town().residence(npc).equals(town.residence(npc))
                    && SettlementPayroll.get(c.level()).account(npc).equals(pay.account(npc)),"NBT changed resident "+npc);
        }
        var orders=land.save(new CompoundTag(),c.level().registryAccess());
        var parcels=orders.getList("Parcels",net.minecraft.nbt.Tag.TAG_COMPOUND);
        var seen=new java.util.HashSet<UUID>();
        for (int i=0;i<parcels.size();i++) {
            var row=parcels.getCompound(i);
            var id=row.getUUID("Id");
            if (!id.equals(first) && !id.equals(second)) continue;
            var order=row.getCompound("HomeOrder");
            var total=land.home(id).bill().values().stream().mapToInt(Integer::intValue).sum();
            check(seen.add(id) && order.getUUID("Order").equals(id) && order.getUUID("Town").equals(town.id())
                    && order.getBoolean("Complete") && order.getInt("Done")==total && order.getInt("Total")==total,
                    "invalid completed order "+id);
        }
        check(seen.size()==2,"missing construction receipt");
        denied(c,first,secondNpc,"Койка уже занята");
        denied(c,second,firstNpc,"Койка уже занята");
        HomeResidence.move(actor,core,first,firstNpc);
        HomeResidence.move(actor,core,second,secondNpc);
        check(saved.equals(image(c)) && orders.equals(land.save(new CompoundTag(),c.level().registryAccess())),
                "cross-claims or duplicate moves altered contracts or orders");
        System.out.println("FRONTIER HOME18 pair houses="+first+","+second+" npc="+firstNpc+","+secondNpc
                +" jobs="+jobA+","+jobB+" treasury="+saved.getLong("Treasury")+" nbt=true replay=true");
    }

    /** Poll once per second after setting the stand clock. A saved observation alone never passes. */
    public static boolean arrived(ServerPlayer actor,BlockPos core,UUID booking,UUID npc,boolean home) {
        var c=SettlementService.context(actor,core,true);
        var plan=Territory.get(c.level()).home(booking);
        var job=ownerAt(c,booking,npc);
        var worker=real(c,npc,plan);
        var o=ResidentRoutineData.get(c.level()).observation(npc);
        var phase=ResidentRoutinePolicy.get().phase(c.level().getDayTime());
        long tick=c.level().getGameTime();
        if (tick%100<20) System.out.println("FRONTIER HOME18 route "+worker.position()+" "+o);
        if (o==null || o.target()==null || !o.phase().equals(phase) || phase.activity()!=(home?REST:WORK)
                || o.state()!=ResidentRoutinePolicy.State.ARRIVED || tick<o.observedAt() || tick-o.observedAt()>60) return false;
        var target=BlockPos.of(o.target());
        check(o.owner().equals(c.town().owner()) && o.core()==core.asLong(),"foreign observation");
        check(home?target.equals(plan.room()):target.distManhattan(BlockPos.of(c.town().vacancy(job).work()))==1,
                "wrong routine destination "+target);
        if (worker.distanceToSqr(Vec3.atBottomCenterOf(target))>2.25) return false;
        if (home) {
            var offset=worker.blockPosition().subtract(plan.door());
            var inward=plan.front().getOpposite();
            int depth=offset.getX()*inward.getStepX()+offset.getZ()*inward.getStepZ();
            if (depth<1 || depth>3 || offset.getY()!=0) return false;
        }
        System.out.println("FRONTIER HOME18 actual "+phase.activity()+" npc="+npc+" pos="+worker.position()+" tick="+tick);
        return true;
    }
}
