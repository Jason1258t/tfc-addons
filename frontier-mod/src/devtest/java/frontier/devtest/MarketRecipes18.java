package frontier.devtest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.GZIPOutputStream;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.Recipe;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import static frontier.devtest.SupplyTest.require;

/** Isolated server evidence only. Preserve machine inputs, chance, output providers and tag alternatives.
 * Serialisation may be lossy or unsupported. This is not a trace of a machine running. */
@EventBusSubscriber(modid="frontier_devtest")
public final class MarketRecipes18 {
    private static final String LOG="FRONTIER RECIPES18 ";

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("frontier-recipes18").requires(s->s.hasPermission(4))
                .executes(c->{
                    try {
                        String line=LOG+collect(c.getSource().getLevel());
                        System.out.println(line);
                        c.getSource().sendSuccess(()->Component.literal(line),false);
                        return 1;
                    } catch(Exception | AssertionError | LinkageError error) {
                        String line="ASSERTFAIL "+LOG+error;
                        System.out.println(line);
                        c.getSource().sendFailure(Component.literal(line));
                        return 0;
                    }
                }));
    }

    private static <T> int tags(BufferedWriter writer,String kind,Registry<T> registry) throws IOException {
        int n=0;
        for(var entry:registry.getTags().toList()) {
            var row=new JsonObject();
            row.addProperty("kind",kind);
            row.addProperty("id",entry.getFirst().location().toString());
            var ids=new JsonArray();
            for(var ref:entry.getSecond()) ids.add(ref.unwrapKey().orElseThrow().location().toString());
            row.add("members",ids);
            writer.write(row.toString());
            writer.newLine();
            n++;
        }
        return n;
    }

    private static String collect(ServerLevel level) throws Exception {
        require(level.getServer().getPlayerCount()==0 && level==level.getServer().overworld(),"empty service world only");
        var dir=FMLPaths.GAMEDIR.get().resolve("logs");
        require(Files.isDirectory(dir) && !Files.isSymbolicLink(dir),"no local log directory");
        var path=dir.resolve("frontier-recipes18.jsonl.gz");
        var digest=MessageDigest.getInstance("SHA-256");
        var ops=level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        int n=0, items, fluids, blocks, codecErrors=0, previewErrors=0;
        try(var raw=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            var zipped=new GZIPOutputStream(new DigestOutputStream(raw,digest));
            var writer=new BufferedWriter(new OutputStreamWriter(zipped,StandardCharsets.UTF_8))) {
            items=tags(writer,"item",BuiltInRegistries.ITEM);
            fluids=tags(writer,"fluid",BuiltInRegistries.FLUID);
            blocks=tags(writer,"block",BuiltInRegistries.BLOCK);
            for(var holder:level.getRecipeManager().getRecipes()) {
                var recipe=holder.value();
                var row=new JsonObject();
                row.addProperty("kind","recipe");
                row.addProperty("id",holder.id().toString());
                row.addProperty("serializer",BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()).toString());
                row.addProperty("class",recipe.getClass().getName());
                row.addProperty("special",recipe.isSpecial());
                try {
                    var output=recipe.getResultItem(level.registryAccess());
                    if(!output.isEmpty()) {
                        row.addProperty("preview",BuiltInRegistries.ITEM.getKey(output.getItem()).toString());
                        row.addProperty("count",output.getCount());
                    }
                } catch(RuntimeException | LinkageError error) {
                    row.addProperty("previewError",error.getClass().getName());
                    previewErrors++;
                }
                try {
                    row.add("payload",Recipe.CODEC.encodeStart(ops,recipe).getOrThrow());
                } catch(RuntimeException | LinkageError error) {
                    row.addProperty("codecError",error.getClass().getName());
                    codecErrors++;
                }
                writer.write(row.toString());
                writer.newLine();
                n++;
            }
        }
        require(n>0 && items>0 && fluids>0 && blocks>0,"empty recipe or tag registry");
        return "OBSERVED recipes="+n+" items="+items+" fluids="+fluids+" blocks="+blocks+
                " codecErrors="+codecErrors+" previewErrors="+previewErrors+" size="+Files.size(path)
                +" sha256="+HexFormat.of().formatHex(digest.digest());
    }
}
