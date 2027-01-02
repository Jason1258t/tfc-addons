package frontier;

import frontier.client.MilkCartRenderer;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Visual count only. Items and ownership never leave the server rack. */
@EventBusSubscriber(modid=Frontier.MOD_ID,bus=EventBusSubscriber.Bus.MOD)
public record MilkCartCargo(int id,UUID cart,int count) implements CustomPacketPayload {
    private static final Type<MilkCartCargo> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(Frontier.MOD_ID,"milk_cart_load"));
    static final StreamCodec<RegistryFriendlyByteBuf,MilkCartCargo> CODEC=new StreamCodec<>() {
        public MilkCartCargo decode(RegistryFriendlyByteBuf buf) {
            return new MilkCartCargo(buf.readVarInt(),buf.readUUID(),buf.readUnsignedByte());
        }
        public void encode(RegistryFriendlyByteBuf buf,MilkCartCargo p) {
            buf.writeVarInt(p.id);buf.writeUUID(p.cart);buf.writeByte(p.count);
        }
    };
    public MilkCartCargo {
        if (count<0 || count>3) throw new IllegalArgumentException("Invalid milk rack size");
    }
    @Override public Type<MilkCartCargo> type() {return TYPE;}

    public static boolean supply(Entity entity) {
        if (!(entity instanceof ContainerEntity)) return false;
        var key=BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return key.getNamespace().equals("tfcastikorcarts") && key.getPath().startsWith("supply_cart/");
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar("1").playToClient(TYPE,CODEC,(data,ctx)->{
            var entity=ctx.player().level().getEntity(data.id);
            if (supply(entity) && entity.getUUID().equals(data.cart)) MilkCartRenderer.update(entity,data.count);
        });
    }

    @EventBusSubscriber(modid=Frontier.MOD_ID)
    public static final class Tracking {
        private static final Map<Entity,Integer> sent=new IdentityHashMap<>();

        // NeoForge starts tracking after sending the spawn bundle. A late viewer must see a parked load too.
        @SubscribeEvent public static void watch(PlayerEvent.StartTracking e) {
            if (!(e.getEntity() instanceof ServerPlayer player) || !supply(e.getTarget())) return;
            var cart=e.getTarget();
            int n=MilkCart.barrelCount(cart);
            if (n>0) PacketDistributor.sendToPlayer(player,new MilkCartCargo(cart.getId(),cart.getUUID(),n));
            // If a second viewer saw a change mid-tick, settle all viewers together at tick end.
            sent.merge(cart,n,(before,now)->before.equals(now)?now:-1);
        }

        @SubscribeEvent public static void sync(ServerTickEvent.Post e) {
            for (var entry:sent.entrySet()) {
                var cart=entry.getKey();
                int n=MilkCart.barrelCount(cart);
                if (entry.getValue()!=n) {
                    PacketDistributor.sendToPlayersTrackingEntity(cart,new MilkCartCargo(cart.getId(),cart.getUUID(),n));
                    entry.setValue(n);
                }
            }
        }

        @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
            if (!e.getLevel().isClientSide()) sent.remove(e.getEntity());
        }
        @SubscribeEvent public static void stop(ServerStoppedEvent e) {sent.clear();}
    }
}
