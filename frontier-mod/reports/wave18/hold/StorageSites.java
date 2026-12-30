package frontier;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import org.objectweb.asm.*;

/** Static preflight on the local NeoForge dev classpath. Does not apply or launch mixins. */
final class StorageSites {
    static void verify() throws IOException {
        var sites=new ArrayList<String>();
        for (String type:new String[]{"chunk/storage/EntityStorage","entity/PersistentEntitySectionManager"}) {
            try (var stream=StorageSites.class.getResourceAsStream("/net/minecraft/world/level/"+type+".class")) {
                new ClassReader(stream).accept(new ClassVisitor(Opcodes.ASM9) {
                    public MethodVisitor visitMethod(int flags,String name,String desc,String signature,String[] exceptions) {
                        if (name.equals("processChunkUnload") && desc.equals("(J)Z")) sites.add("unload");
                        return new MethodVisitor(Opcodes.ASM9) {
                            public void visitMethodInsn(int opcode,String owner,String target,String descriptor,boolean itf) {
                                if (opcode!=Opcodes.INVOKEVIRTUAL || !owner.equals("net/minecraft/world/level/chunk/storage/SimpleRegionStorage")) return;
                                if (name.equals("loadEntities") && target.equals("read") &&
                                        descriptor.equals("(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;")) sites.add("read");
                                if (name.equals("storeEntities") && target.equals("write") &&
                                        descriptor.equals("(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Ljava/util/concurrent/CompletableFuture;")) sites.add("write");
                            }
                        };
                    }
                },ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        }
        Collections.sort(sites);
        if (!sites.equals(java.util.List.of("read","unload","write","write"))) throw new AssertionError(sites);
        System.out.println("NeoForge classpath sites "+sites);
    }
}
