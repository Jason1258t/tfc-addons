package frontier;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import static frontier.MailRoutes.*;
import static frontier.Territory.require;

/** One sealed consignment. The display is only a key to the cargo in frontier_mail.dat. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class MailRescue {
    private MailRescue() {}
    static final int LIMIT_TICKS=1200, QUIET=60;
    private static final String KEY="FrontierSealedMail";
    private static final TagKey<EntityType<?>> PREDATORS=TagKey.create(Registries.ENTITY_TYPE,
            ResourceLocation.parse("tfc:land_predators"));

    record Seal(UUID lost,UUID marker,BlockPos site,String cause,boolean returning) {
        Seal {
            require(!lost.equals(LandBook.NONE) && !marker.equals(LandBook.NONE) && !lost.equals(marker)
                    && possible(cause,false,false),"Проверьте печать и причину гибели");
            site=site.immutable();
        }
        CompoundTag write() {
            var n=new CompoundTag();
            n.putUUID("Lost",lost); n.putUUID("Marker",marker); n.putLong("Site",site.asLong());
            n.putString("Cause",cause); n.putBoolean("Returning",returning);
            return n;
        }
        static Seal read(CompoundTag n) {
            return new Seal(n.getUUID("Lost"),n.getUUID("Marker"),BlockPos.of(SettlementData.number(n,"Site")),
                    n.getString("Cause"),n.getBoolean("Returning"));
        }
    }

    // Only isolated accidents are candidates. A fall after a hit is still an attack.
    static boolean possible(String cause,boolean violence,boolean tried) {
        return !violence && !tried && switch(cause) {
            case "minecraft:fall","minecraft:starve","minecraft:cramming" -> true;
            default -> false;
        };
    }

    static String incident(String cause,boolean violence,boolean tried) {
        if (tried) return "Сменщик погиб";
        if (violence) return "Курьер погиб после нападения";
        return switch (cause) {
            case "minecraft:in_fire","minecraft:on_fire","minecraft:hot_floor","minecraft:lava","minecraft:campfire" ->
                    "Курьер погиб от огня или жара";
            case "minecraft:explosion","minecraft:player_explosion" -> "Курьер погиб при взрыве";
            case "minecraft:fall" -> "Падение курьера, подход небезопасен";
            default -> "Не удалось подтвердить безопасность места гибели";
        };
    }

    static void validate(Trip t) {
        var seal=t.seal;
        if (seal==null) {
            require(t.phase!=Phase.RESCUE && t.watch==0,"Нет печати отправления");
            return;
        }
        require(t.phase!=Phase.WAIT && !seal.lost.equals(t.worker) && !t.cargo.isEmpty()
                && t.watch>=0 && t.watch<=LIMIT_TICKS && t.watch%10==0
                && (!seal.returning || t.phase!=Phase.OUT)
                && (t.worker==null || t.watch>=QUIET),"Сверьте рейс преемника");
    }

    static void seal(MailRoutes book,Trip t,Seal seal) {
        require(book.trips.get(t.id)==t && t.seal==null && seal.lost.equals(t.worker)
                && (t.phase==Phase.OUT || t.phase==Phase.BACK) && seal.returning==(t.phase==Phase.BACK)
                && !t.cargo.isEmpty(),"Отправление нельзя передать дважды");
        t.walk.stop();
        t.worker=null; t.job=null; t.seal=seal; t.phase=Phase.RESCUE; t.retryAt=0;
        t.planned=false; t.stand=t.meeting=null; t.attempts=0;
        t.status="Посылка опечатана. Проверяем место гибели";
        book.changed();
    }

    // Resolve the original assignment even if work is currently suspended or the NPC has zero health.
    static UUID carrierJob(SettlementRoster.Town town,UUID worker) {
        var person=town.residence(worker);
        if (!MailStaff.eligible(person,town.owner())) return null;
        return person.form()==SettlementResidency.Form.PRIVATE
                ?person.contract().id():town.resident(worker).vacancy();
    }

    static void death(ServerLevel l,LivingEntity npc,DamageSource source,UUID job) {
        var book=MailRoutes.get(l);
        if (book.quarantined()) return;
        for (var t:book.trips.values()) if (npc.getUUID().equals(t.worker) && job.equals(t.job) && t.phase!=Phase.HELD) {
            try {
                if (t.phase==Phase.WAIT || t.phase==Phase.COLLECT) { book.cancel(t); return; }
                String cause=source.typeHolder().unwrapKey().map(k->k.location().toString()).orElse("");
                var site=npc.blockPosition();
                boolean violent=source.getEntity()!=null || source.getDirectEntity()!=null
                        || npc.getLastHurtByMob()!=null || npc.getKillCredit()!=null;
                if (!possible(cause,violent,t.seal!=null) || !(npc instanceof Mob mob)
                        || npc.isOnFire() || npc.isInWaterOrBubble() || npc.isFullyFrozen()
                        || site.getY()!=t.source(book).getY() || !safe(l,mob,site) || !FreeFarmCounter.unclaimed(l,site)) {
                    abort(l,book,t,incident(cause,violent,t.seal!=null));
                    return;
                }
                var parcel=new Display.ItemDisplay(EntityType.ITEM_DISPLAY,l);
                parcel.setPos(Vec3.atBottomCenterOf(site).add(0,.35,0));
                parcel.setCustomName(Component.literal("Запечатанная посылка"));
                parcel.setCustomNameVisible(true);
                parcel.setInvulnerable(true);
                parcel.getSlot(0).set(new ItemStack(Items.CHEST));
                parcel.getPersistentData().putUUID(KEY,t.id);
                seal(book,t,new Seal(npc.getUUID(),parcel.getUUID(),site,cause,t.phase==Phase.BACK));
                if (!l.addFreshEntity(parcel)) abort(l,book,t,"Не удалось опечатать посылку");
            } catch (RuntimeException | LinkageError failure) {
                t.walk.stop(); t.retryAt=0; t.phase=Phase.HELD; book.changed();
                org.slf4j.LoggerFactory.getLogger("frontier").warn("Mail accident {} held",t.id,failure);
            }
            return;
        }
    }

    private static boolean danger(Entity e) {
        return e.isAlive() && (e instanceof Enemy || e.getType().is(PREDATORS)
                || e instanceof Mob m && (m.isAggressive() || m.getTarget()!=null)
                || e instanceof PrimedTnt || e instanceof FallingBlockEntity || e instanceof AreaEffectCloud
                || e instanceof Projectile && e.getDeltaMovement().lengthSqr()>.001);
    }

    private static boolean loaded(ServerLevel l,BlockPos p) {
        return l.hasChunkAt(p) && l.areEntitiesLoaded(ChunkPos.asLong(p)) && l.isPositionEntityTicking(p);
    }

    static boolean exhausted(int watch) { return watch>=LIMIT_TICKS; }

    private static boolean safe(ServerLevel l,Mob mob,BlockPos p) {
        if (!loaded(l,p) || !l.getWorldBorder().isWithinBounds(p) || !CourierWalk.clear(l,p)
                || l.isThundering() && l.canSeeSky(p)) return false;
        // Never load chunks to make an area look empty. Inspect loaded entities and the ground around the walk.
        for (int x:new int[]{-12,0,12}) for (int z:new int[]{-12,0,12})
            if (!loaded(l,p.offset(x,0,z))) return false;
        if (l.getEntities(mob,new AABB(p),e->e instanceof LivingEntity && e.isAlive()).size()>1
                || WalkNodeEvaluator.getPathTypeStatic(mob,p)!=PathType.WALKABLE
                || !l.getEntities(mob,new AABB(p).inflate(12,6,12),MailRescue::danger).isEmpty()) return false;
        for (var q:BlockPos.betweenClosed(p.offset(-1,-1,-1),p.offset(1,1,1))) {
            var s=l.getBlockState(q);
            if (!s.getFluidState().isEmpty() || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.POWDER_SNOW)
                    || s.is(Blocks.CACTUS) || s.is(Blocks.CAMPFIRE) || s.is(Blocks.SOUL_CAMPFIRE)
                    || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.WITHER_ROSE) || s.is(Blocks.TRIPWIRE)
                    || s.is(net.minecraft.tags.BlockTags.FIRE) || s.is(net.minecraft.tags.BlockTags.PRESSURE_PLATES)) return false;
        }
        return true;
    }

    static boolean clearPath(List<BlockPos> path,Predicate<BlockPos> safe) {
        return !path.isEmpty() && path.stream().allMatch(safe);
    }

    private static boolean bound(Trip t,Display.ItemDisplay marker) {
        var data=marker.getPersistentData();
        return t!=null && t.phase==Phase.RESCUE && t.seal!=null && marker.isAlive()
                && t.seal.marker.equals(marker.getUUID()) && marker.blockPosition().equals(t.seal.site)
                && data.hasUUID(KEY) && data.getUUID(KEY).equals(t.id) && marker.getSlot(0).get().is(Items.CHEST);
    }

    @SubscribeEvent public static void cleanup(EntityTickEvent.Post e) {
        if (!(e.getEntity() instanceof Display.ItemDisplay d) || d.tickCount%20!=0
                || !(d.level() instanceof ServerLevel l) || !d.getPersistentData().hasUUID(KEY)) return;
        var book=MailRoutes.get(l);
        if (!book.quarantined() && !bound(book.trips.get(d.getPersistentData().getUUID(KEY)),d)) d.discard();
    }

    private static void abort(ServerLevel l,MailRoutes book,Trip t,String reason) {
        try {
            var extra=MailBag.companion(book,t);
            if (extra!=null && extra.ticket!=null) MailCourier.fence(l,extra,".discard");
            if (t.ticket!=null) MailCourier.fence(l,t,".discard");
            refund(book,t,reason);
        } catch (RuntimeException error) {
            t.walk.stop(); t.retryAt=0; t.phase=Phase.HELD; book.changed();
            throw error;
        }
        notifyOwner(l,book.boxes.get(t.to));
        if (t.from!=null) notifyOwner(l,book.boxes.get(t.from));
        if (t.seal!=null && l.getEntity(t.seal.marker) instanceof Display.ItemDisplay d
                && d.getPersistentData().hasUUID(KEY) && t.id.equals(d.getPersistentData().getUUID(KEY))) d.discard();
    }

    private static void notifyOwner(ServerLevel l,Address a) {
        var player=l.getServer().getPlayerList().getPlayer(a.owner);
        if (player!=null) player.displayClientMessage(Component.literal("Почта · "+a.note),false);
    }

    static void refund(MailRoutes book,Trip t,String reason) {
        require(book.trips.get(t.id)==t && (t.phase==Phase.RESCUE || t.phase==Phase.OUT || t.phase==Phase.BACK),
                "Рейс уже закрыт");
        var extra=MailBag.companion(book,t);
        if (extra!=null) refund(book,extra,reason);
        var dest=book.boxes.get(t.to);
        if (t.depot!=null) {
            MailReturns.store(book,t);
            return;
        }
        if (t.ticket==null) {
            var src=book.boxes.get(t.from);
            require(src.returned.isEmpty(),"Заберите прежний возврат");
            src.returned=t.cargo;
            src.note=reason+". Заберите возврат";
            dest.note=reason+". Посылка возвращена отправителю";
        } else {
            dest.refund(t);
            dest.note=reason+". Заберите весь резерв";
        }
        t.cargo=ItemStack.EMPTY;
        book.close(t);
    }

    static boolean ready(ServerLevel l,MailRoutes book,Trip t) {
        if (t.seal==null) return true;
        if (t.risk || t.ticket!=null && !KitchenTfc.fresh(KitchenReadiness.detached(l,t.cargo))) {
            abort(l,book,t,t.risk?"Опасность на маршруте":"Блюдо испортилось");
            return false;
        }
        if (t.phase!=Phase.RESCUE) return true;
        var site=t.seal.site;
        if (!loaded(l,site)) { t.walk.stop(); t.status="Ждём загрузки места гибели"; return false; }
        if (!(l.getEntity(t.seal.marker) instanceof Display.ItemDisplay d) || !bound(t,d)
                || !FreeFarmCounter.unclaimed(l,site) || !CourierWalk.clear(l,site)
                || !l.getEntities((Entity)null,new AABB(site).inflate(12,6,12),MailRescue::danger).isEmpty()) {
            abort(l,book,t,"Подход небезопасен или посылка утрачена");
            return false;
        }
        if (!MailCourier.shift(l)) { t.walk.stop(); t.status="Ждём смены"; return false; }
        if (exhausted(t.watch)) { abort(l,book,t,"Не удалось безопасно забрать отправление"); return false; }
        t.watch+=10;
        book.changed();
        if (t.watch<QUIET) { t.status="Проверяем место гибели"; return false; }
        return true;
    }

    static void recover(ServerLevel l,MailRoutes book,Trip t,CourierAccess a) {
        var site=t.seal.site;
        var mob=a.mob();
        var center=a.binding().core().atY(site.getY());
        if (!safe(l,mob,site) || mob.getUUID().equals(t.seal.lost)) {
            abort(l,book,t,"Опасность у посылки");
            return;
        }
        if (t.stand==null) {
            List<BlockPos> best=List.of();
            for (var dir:Direction.Plane.HORIZONTAL) {
                var dest=site.relative(dir);
                if (!CourierWalk.clear(l,dest)) continue;
                var path=PostRoute.preview(l,mob,center,dest);
                if ((best.isEmpty() || path.size()<best.size()) && clearPath(path,p->safe(l,mob,p))
                        && FreeFarmCounter.unclaimed(l,path.toArray(BlockPos[]::new))) best=path;
            }
            if (best.isEmpty()) { abort(l,book,t,"Нет безопасного пути к посылке"); return; }
            t.stand=best.getLast();
        }
        if (t.worker==null) appoint(book,t,mob.getUUID(),a.binding().job());
        t.status="Сменщик идёт за опечатанной посылкой";
        if (!t.walk.meet(l,a,site,t.stand)) return;
        if (!(l.getEntity(t.seal.marker) instanceof Display.ItemDisplay d) || !bound(t,d)
                || mob.distanceToSqr(d)>4 || !mob.hasLineOfSight(d) || !safe(l,mob,site)) {
            abort(l,book,t,"Нельзя безопасно забрать отправление");
            return;
        }
        take(book,t,mob.getUUID(),d.getUUID(),d.blockPosition());
        d.discard();
    }

    static void appoint(MailRoutes book,Trip t,UUID worker,UUID job) {
        require(book.trips.get(t.id)==t && t.phase==Phase.RESCUE && !t.risk && t.worker==null
                && t.watch>=QUIET && t.watch<=LIMIT_TICKS && !t.seal.lost.equals(worker)
                && !LandBook.NONE.equals(worker) && !LandBook.NONE.equals(job)
                && book.trips.values().stream().noneMatch(q->worker.equals(q.worker)),
                "Сменщик уже занят или рейс изменился");
        t.worker=worker; t.job=job;
        book.changed();
    }

    static void take(MailRoutes book,Trip t,UUID worker,UUID marker,BlockPos site) {
        require(t.phase==Phase.RESCUE && !t.risk && book.trips.get(t.id)==t && worker.equals(t.worker)
                && !worker.equals(t.seal.lost) && t.seal.marker.equals(marker) && t.seal.site.equals(site),
                "Сверьте печать и сменщика");
        t.phase=t.seal.returning?Phase.BACK:Phase.OUT;
        t.status="Сменщик получил посылку"; t.stand=null; t.planned=false;
        book.changed();
    }

    static void guard(ServerLevel l,MailRoutes book,Trip t,Mob mob) {
        t.walk.guard(p->{
            try {
                if (!t.risk && safe(l,mob,p)) return true;
            } catch (RuntimeException | LinkageError unknown) {
                org.slf4j.LoggerFactory.getLogger("frontier").warn("Mail route {} unsafe",t.id,unknown);
            }
            t.risk=true; book.changed();
            return false;
        });
    }
}
