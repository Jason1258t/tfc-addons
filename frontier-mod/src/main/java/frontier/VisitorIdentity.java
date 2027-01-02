package frontier;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/** Идентификатор именно посетителя конкретного рынка, а не произвольного Easy NPC с тем же UUID. */
public record VisitorIdentity(UUID npc, UUID owner, String dimension, BlockPos core) {
    public VisitorIdentity {
        Objects.requireNonNull(npc);
        Objects.requireNonNull(owner);
        Objects.requireNonNull(core);
        if (dimension == null || ResourceLocation.tryParse(dimension) == null) throw new IllegalArgumentException("Invalid visitor dimension");
        core = core.immutable();
    }

    public ResourceLocation marker() {
        String key = dimension + "|" + core.asLong() + "|" + owner + "|" + npc;
        return ResourceLocation.fromNamespaceAndPath("frontier",
                "visitor/" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
    }

    public boolean matches(UUID actualUuid, ResourceLocation actualMarker, String actualDimension) {
        return npc.equals(actualUuid) && marker().equals(actualMarker) && dimension.equals(actualDimension);
    }
}
