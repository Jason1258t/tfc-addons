package frontier;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.network.connection.ConnectionType;

public final class MilkCartPayloadChecks {
    public static void verify() {
        var cart=UUID.randomUUID();
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),RegistryAccess.EMPTY,ConnectionType.NEOFORGE);
        try {
            for (int n=0;n<4;n++) {
                var sent=new MilkCartCargo(416,cart,n);
                MilkCartCargo.CODEC.encode(buf,sent);
                if (buf.readableBytes()!=19 || !sent.equals(MilkCartCargo.CODEC.decode(buf)) || buf.isReadable())
                    throw new AssertionError("cargo packet "+n);
            }
            for (int n:new int[]{4,255}) {
                buf.writeVarInt(416);buf.writeUUID(cart);buf.writeByte(n);
                try {
                    MilkCartCargo.CODEC.decode(buf);
                    throw new AssertionError("out-of-range load");
                } catch (IllegalArgumentException expected) {}
            }
        } finally {buf.release();}
        System.out.println("MilkCartCargo PASS four counts and two invalid packets");
    }
}
