package frontier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Separate channel, independent of the ordinals in the land register. Writes consume a server offer. */
@EventBusSubscriber(modid=Frontier.MOD_ID,bus=EventBusSubscriber.Bus.MOD)
public record HomeRequest(int menu,View view,BlockPos a,BlockPos b,int facing,int wood,int index,
                          Action action,long signature) implements CustomPacketPayload {
    // Append only. SITE is the original solid-window plan.
    public enum View {
        SITE, STAFF, PANES, ROAD, PANE_ROAD, WITHDRAW, RELEASE, REHOUSE;
        public boolean panes() {return this==PANES || this==PANE_ROAD;}
        public boolean road() {return this==ROAD || this==PANE_ROAD;}
        public static View project(boolean panes,boolean road) {
            return road?(panes?PANE_ROAD:ROAD):(panes?PANES:SITE);
        }
    }
    public enum Action { REVIEW, BOOK, CANCEL, SIGN, MOVE, TREASURY, BED, OPEN, INVITE, HIRE, ADVANCE, PAUSE, RESUME, REASSIGN, RECALL, RESTORE, WRITE_OFF, CLOSE_JOB, RELEASE_HOME, REHOUSE, REBIND }

    public HomeRequest with(Action next,long token) {
        return new HomeRequest(menu,view,a,b,facing,wood,index,next,token);
    }

    private static final Type<HomeRequest> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(Frontier.MOD_ID,"home_request"));
    static final StreamCodec<RegistryFriendlyByteBuf,HomeRequest> CODEC=new StreamCodec<>() {
        public HomeRequest decode(RegistryFriendlyByteBuf buf) {
            return new HomeRequest(buf.readVarInt(),buf.readEnum(View.class),buf.readBlockPos(),buf.readBlockPos(),
                    buf.readVarInt(),buf.readVarInt(),buf.readVarInt(),buf.readEnum(Action.class),buf.readLong());
        }
        public void encode(RegistryFriendlyByteBuf buf,HomeRequest q) {
            buf.writeVarInt(q.menu);buf.writeEnum(q.view);buf.writeBlockPos(q.a);buf.writeBlockPos(q.b);
            buf.writeVarInt(q.facing);buf.writeVarInt(q.wood);buf.writeVarInt(q.index);
            buf.writeEnum(q.action);buf.writeLong(q.signature);
        }
    };
    @Override public Type<HomeRequest> type() {return TYPE;}

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE,CODEC,(q,ctx)->{
            if (ctx.player() instanceof ServerPlayer player && player.containerMenu instanceof FactoriaCoreMenu menu
                    && menu.containerId==q.menu && menu.stillValid(player) && menu.allowMapRequest(player.serverLevel().getGameTime()))
                ctx.reply(new LandBook.Page(q.menu,HomeBook.page(player,q)));
        });
    }
}
