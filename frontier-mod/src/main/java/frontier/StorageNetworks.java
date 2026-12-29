package frontier;

import frontier.NetworkLedger.Grant;
import frontier.SettlementService.Context;
import frontier.StorageController.Root;
import java.lang.ref.WeakReference;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;

import static frontier.Territory.require;

/** Approval of one controller, including later additions. Never infer membership from nearby blocks. */
@EventBusSubscriber(modid=Frontier.MOD_ID)
public final class StorageNetworks {
    private static final String KEY="FrontierNetworkOrigin";
    private StorageNetworks() {}

    static boolean principal(String block) {
        return switch(block) {
            case "functionalstorage:storage_controller","functionalstorage:framed_storage_controller",
                    "create:item_vault","create:fluid_tank","better_fluids:iron_tank","better_fluids:iron_tank_plate",
                    "better_fluids:iron_tank_quarter","better_fluids:iron_tank_bevel" -> true;
            default -> false;
        };
    }

    private static boolean iron(String block) {return principal(block) && block.startsWith("better_fluids:");}

    static boolean tank(String block) {return block.equals("create:fluid_tank") || iron(block);}

    static CompoundTag origin(String dimension,BlockPos pos,UUID actor,UUID seal) {
        var n=new CompoundTag();
        n.putString("Dimension",dimension);
        n.putLong("Pos",pos.asLong());
        n.putUUID("Owner",actor);
        n.putUUID("Seal",seal);
        return n;
    }

    // A survey is not proof of ownership. Record who placed each eligible anchor, never its stock.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void place(BlockEvent.EntityPlaceEvent e) {
        if (!(e.getLevel() instanceof ServerLevel level) || !(e.getEntity() instanceof ServerPlayer actor)
                || actor instanceof FakePlayer || e instanceof BlockEvent.EntityMultiPlaceEvent
                || actor.serverLevel()!=level || !actor.mayBuild() || actor.isSpectator()) return;
        var pos=e.getPos();
        var state=level.getBlockState(pos);
        if (!principal(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())
                || state.getBlock()==e.getBlockSnapshot().getState().getBlock()) return;
        var be=level.getBlockEntity(pos);
        if (be!=null && !be.isRemoved()) {
            remember(level,be,actor.getUUID());
        }
    }

    private static void remember(ServerLevel level,BlockEntity be,UUID actor) {
        be.getPersistentData().put(KEY,origin(level.dimension().location().toString(),be.getBlockPos(),actor,UUID.randomUUID()));
        be.setChanged();
    }

    static boolean proves(Grant g,String dimension,String block,CompoundTag stamp) {
        return g.block().equals(block) && origin(dimension,g.anchor(),g.owner(),g.seal()).equals(stamp);
    }

    private static boolean permitted(Context c,BlockPos pos) {
        return accessibleLand(c,pos) && CourierAccess.permitted(c.level(),c.actor(),new BlockPos[]{pos});
    }

    private static boolean accessibleLand(Context c,BlockPos pos) {
        var l=c.level();
        var town=c.town().id();
        var land=Territory.get(l);
        if (!l.isInWorldBounds(pos) || !l.getWorldBorder().isWithinBounds(pos) || !land.inside(town,pos)
                || l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null
                || !l.mayInteract(c.actor(),pos)) return false;
        var p=land.at(pos);
        if (p!=null) return town.equals(p.town()) && c.actor().getUUID().equals(p.owner())
                && p.state()==Territory.State.ACTIVE && land.certificate(p.id())==null
                && (p.kind()==Territory.Kind.STORAGE || p.kind()==Territory.Kind.BUILDING);
        var f=LandSurvey.get(l).at(pos);
        return f==null || town.equals(f.town()) && (f.use()==LandSurvey.Use.STORAGE || f.use()==LandSurvey.Use.WORKSHOP);
    }

    record Offer(Grant grant,BlockPos selected,long revision,long nonce,long expires,boolean enable,
                 WeakReference<BlockEntity> observed) {
        private boolean current(LandBook.Request q,UUID town,UUID actor,long now) {
            return grant.belongs(town,actor) && q.id().equals(town) && selected.equals(q.first())
                    && grant.anchor().equals(q.last()) && nonce!=0 && q.revision()==nonce && q.choice()==0
                    && now<expires;
        }
        boolean matches(LandBook.Request q,UUID town,UUID actor,long now) {
            return current(q,town,actor,now)
                    && q.action()==(enable?LandBook.Action.CONNECT_NETWORK:LandBook.Action.DISCONNECT_NETWORK);
        }
        boolean irrigationMatches(LandBook.Request q,UUID town,UUID actor,long now) {
            return !enable && tank(grant.block()) && observed.get()!=null && current(q,town,actor,now)
                    && q.action()==(grant.irrigation()==null?LandBook.Action.SET_IRRIGATION:LandBook.Action.CLEAR_IRRIGATION);
        }
    }

    /** Only a non-null id authorizes automation. Never cache this decision between operations. */
    public record Irrigation(UUID id,String reason,boolean conflict) {}

    public static Irrigation irrigation(Context c,BlockPos port) {
        try {
            return irrigation(c,Network.resolve(c,port),NetworkLedger.get(c.level()));
        } catch (IllegalArgumentException|IllegalStateException bad) {
            return new Irrigation(null,"Не удалось проверить разрешение на бак",false);
        }
    }

    // Only for the live snapshot just resolved by the caller in the same quote.
    static Irrigation irrigation(Context c,Network n,NetworkLedger ledger) {
        if (n==null || !tank(n.root.block())) return new Irrigation(null,"Проверьте бак за вентилем и доступ к нему",false);
        if (n.conflict(ledger)) return new Irrigation(null,CONFLICT,true);
        var g=n.active(c,ledger);
        if (g==null) return new Irrigation(null,"Подключите бак в книге земель",false);
        if (g.irrigation()==null) return new Irrigation(null,SHARED,false);
        if (!n.accessible(c)) return new Irrigation(null,INCOMPLETE,false);
        return new Irrigation(g.irrigation(),DEDICATED,false);
    }

    private static final String CONFLICT="В баке несколько разрешений. Разделите баки";
    private static final String SHARED="Общий бак. Выделите для полива отдельный бак";
    private static final String DEDICATED="Бак выделен для полива";
    private static final String INCOMPLETE="Проверьте загрузку и доступ ко всем секциям бака";

    // A snapshot contains only identity and topology. Changes in membership are deliberately
    // absent from both the offer and the persistent authority.
    record Network(Root root,Set<BlockPos> sections,int count) {
        static Network resolve(Context c,BlockPos pos) {
            if (!permitted(c,pos)) return null;
            var l=c.level();
            var root=StorageController.at(l,pos).or(()->StorageController.port(l,pos)).orElse(null);
            if (root==null || !principal(root.block()) || !permitted(c,root.pos())) return null;
            if (iron(root.block())) {
                var sections=StorageController.linked(l,root.pos());
                return sections.contains(pos)?new Network(root,sections,sections.size()):null;
            }
            return new Network(root,root.sections(),StorageController.links(root));
        }

        boolean contains(Grant g) {
            if (iron(root.block())) return iron(g.block()) && sections.contains(g.anchor());
            if (!root.block().equals(g.block())) return false;
            // Create can nominate a different lead section on expansion.
            return root.pos().equals(g.anchor()) || root.block().startsWith("create:") && sections.contains(g.anchor());
        }

        boolean includes(Context c,Grant g) {
            var l=c.level();
            var pos=g.anchor();
            if (!contains(g) || !permitted(c,pos)) return false;
            var chunk=l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            var be=chunk==null?null:chunk.getBlockEntities().get(pos);
            return be!=null && !be.isRemoved() && proves(g,l.dimension().location().toString(),
                    BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString(),
                    be.getPersistentData().getCompound(KEY));
        }

        // A second anchor can belong to another town, be inaccessible or have lost its
        // signature. It still vetoes automatic draw. Do not select a winner by iteration order.
        boolean conflict(NetworkLedger ledger) {
            boolean found=false;
            for (var pos:sections) if (ledger.at(pos)!=null) {
                if (found) return true;
                found=true;
            }
            return false;
        }

        boolean accessible(Context c) {
            if (!c.town().owner().equals(c.actor().getUUID()) || !c.actor().isAlive()
                    || c.actor().isSpectator() || !c.actor().mayBuild() || c.actor().serverLevel()!=c.level()) return false;
            for (var pos:sections) if (!accessibleLand(c,pos)) return false;
            if (!CourierAccess.permitted(c.level(),c.actor(),sections.toArray(BlockPos[]::new))) return false;
            if (!iron(root.block())) return true;
            // Better Fluids has no declared volume. Its walk skips unloaded neighbors.
            // A partial component cannot establish the absence of another grant.
            var level=c.level();
            var directions=Direction.values();
            for (var pos:sections) for (var direction:directions) {
                var next=pos.relative(direction);
                if (sections.contains(next) || !level.isInWorldBounds(next)) continue;
                var chunk=level.getChunkSource().getChunkNow(next.getX()>>4,next.getZ()>>4);
                if (chunk==null) return false;
                var block=BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(next).getBlock()).toString();
                if (iron(block) && StorageController.port(level,next).isEmpty()) return false;
            }
            return true;
        }

        Grant active(Context c,NetworkLedger ledger) {
            for (var g:ledger.own(c.town().id(),c.actor().getUUID())) if (includes(c,g)) return g;
            return null;
        }
    }

    private static void offer(Context c,FactoriaCoreMenu menu,NetworkLedger ledger,Grant grant,BlockPos selected,
                              boolean enable,BlockEntity observed,CompoundTag card) {
        long nonce=UUID.randomUUID().getLeastSignificantBits();
        menu.networkOffer=new Offer(grant,selected,ledger.revision(),nonce,c.level().getGameTime()+1200,
                enable,new WeakReference<>(observed));
        card.putLong("Anchor",grant.anchor().asLong());
        card.putUUID("Town",grant.town());
        card.putBoolean("Enable",enable);
        card.putLong("Signature",nonce);
    }

    // Allow withdrawal after loss of the physical block. This path reads the owner's ledger only.
    static void withdrawal(Context c,BlockPos selected,CompoundTag out) {
        if (!(c.actor().containerMenu instanceof FactoriaCoreMenu menu)
                || out.getCompound("Device").contains("Signature")) return;
        var ledger=NetworkLedger.get(c.level());
        if (ledger.quarantined()) return;
        var g=ledger.at(selected);
        if (g==null || !g.belongs(c.town().id(),c.actor().getUUID())) return;
        var card=out.getCompound("Device");
        if (!card.contains("Pos")) {
            card.putLong("Pos",selected.asLong());
            card.putString("Id",g.block());
            card.putString("Name","Запись о подключении");
            card.putString("Kind","Разрешение без подтверждения устройства");
            card.putString("Hint","Осмотрите прежнюю точку. Для снятия разрешения блок не нужен");
        }
        card.putString("Access","Связь не подтверждена. Доступен отзыв разрешения");
        offer(c,menu,ledger,g,selected,false,null,card);
        out.put("Device",card);
    }

    static void review(Context c,BlockPos selected,CompoundTag card) {
        if (!(c.actor().containerMenu instanceof FactoriaCoreMenu menu)) return;
        var type=StorageCatalog.find(card.getString("Id"));
        if (type==null || !principal(card.getString("Id")) && !switch(type) {
            case CONTROLLER,EXTENSION,DRAWER,FLUID_DRAWER,COMPACT,ARMORY,ENDER -> true;
            default -> false;
        }) return;
        try {
            var ledger=NetworkLedger.get(c.level());
            var town=c.town().id();
            var actor=c.actor().getUUID();
            var local=ledger.at(selected);
            var network=Network.resolve(c,selected);
            Grant grant=null;
            boolean enable=false;
            BlockEntity observed=null;
            if (local!=null && local.belongs(town,actor) && (network==null || !network.includes(c,local))) {
                // A missing/replaced controller cannot inherit the entry. Only revoke that exact old one.
                grant=local;
                card.putString("Access","Связь утрачена. Можно отозвать старое разрешение");
            } else if (network!=null) {
                var root=network.root;
                // Joined networks may have two independent grants. Prefer the selected anchor.
                grant=local!=null && local.belongs(town,actor)?local:network.active(c,ledger);
                card.putString("Network",root.kind()+" · "+root.pos().toShortString());
                card.putInt("Links",network.count);
                if (grant==null) {
                    var stamp=root.entity().getPersistentData().getCompound(KEY);
                    if (ledger.at(root.pos())!=null || !stamp.hasUUID("Seal") || !stamp.hasUUID("Owner")
                            || !actor.equals(stamp.getUUID("Owner"))) {
                        card.putString("Access","Не подтверждено размещение контроллера владельцем поселения");
                        return;
                    }
                    grant=new Grant(town,actor,root.pos(),root.block(),stamp.getUUID("Seal"));
                    require(network.includes(c,grant),"Изменился блок контроллера");
                    observed=root.entity();
                    enable=true;
                    card.putString("Access","Сеть отключена");
                } else {
                    card.putString("Access","Подключена вся сеть, включая новые секции");
                    if (tank(root.block())) {
                        boolean dedicated=grant.irrigation()!=null;
                        boolean conflict=network.conflict(ledger);
                        boolean available=!conflict && network.accessible(c);
                        card.putBoolean("Dedicated",dedicated);
                        card.putBoolean("CanDesignate",dedicated || available);
                        card.putString("Irrigation",conflict?CONFLICT:!available?INCOMPLETE:dedicated?DEDICATED:SHARED);
                        if (dedicated || available) observed=root.entity();
                    }
                }
            } else {
                card.putString("Access","Нет подтверждённой связи с доступным контроллером");
                return;
            }
            offer(c,menu,ledger,grant,selected,enable,observed,card);
        } catch (IllegalArgumentException|IllegalStateException bad) {
            card.putString("Access","Не удалось подтвердить связь. Проверьте устройство и права");
        }
    }

    private static Offer consume(Context c,LandBook.Request q,boolean irrigation) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.networkOffer;
        menu.networkOffer=null;
        require(menu.stillValid(c.actor()) && menu.containerId==q.menu() && menu.corePos().asLong()==c.town().core()
                && offer!=null && (irrigation?
                offer.irrigationMatches(q,c.town().id(),c.actor().getUUID(),c.level().getGameTime()):
                offer.matches(q,c.town().id(),c.actor().getUUID(),c.level().getGameTime())),
                "Снова осмотрите сеть");
        return offer;
    }

    static void applyIrrigation(Context c,LandBook.Request q,CompoundTag out) {
        var offer=consume(c,q,true);
        var ledger=NetworkLedger.get(c.level());
        var network=Network.resolve(c,offer.selected);
        require(network!=null && network.includes(c,offer.grant) && network.root.entity()==offer.observed.get(),
                "Бак или доступ изменились. Снова осмотрите сеть");
        boolean dedicate=q.action()==LandBook.Action.SET_IRRIGATION;
        if (dedicate) {
            require(!network.conflict(ledger),CONFLICT);
            require(network.accessible(c) && SettlementService.hiringOpen(c.core()),INCOMPLETE);
        }
        ledger.designate(offer.grant,offer.revision,dedicate);
        out.putLong("Anchor",offer.grant.anchor().asLong());
        out.putString("Message",dedicate?"Бак выделен. Поручите полив у вентиля":"Назначение снято. Бак снова общий");
    }

    static void apply(Context c,LandBook.Request q,CompoundTag out) {
        var offer=consume(c,q,false);
        var ledger=NetworkLedger.get(c.level());
        if (offer.enable) {
            var network=Network.resolve(c,offer.selected);
            require(network!=null && network.root.entity()==offer.observed.get()
                    && network.root.pos().equals(offer.grant.anchor()) && network.includes(c,offer.grant)
                    && network.active(c,ledger)==null && SettlementService.hiringOpen(c.core()),
                    "Контроллер, доступ или связь изменились");
        }
        ledger.change(offer.grant,offer.revision,offer.enable);
        out.putLong("Anchor",offer.grant.anchor().asLong());
        out.putString("Message",offer.enable?"Сеть подключена вместе с будущими расширениями":"Разрешение отозвано");
    }
}
