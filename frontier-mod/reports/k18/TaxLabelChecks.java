package frontier.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.Bootstrap;

/** A negative NextRate means no change. Zero is a valid scheduled exemption. */
public final class TaxLabelChecks {
    private static String label(JsonObject dictionary,int next,String expected) {
        var card=new CompoundTag();
        card.putLong("Period",0);
        card.putInt("Rate",1000);
        card.putInt("NextRate",next);
        var text=(TranslatableContents)FarmTaxScreen.nextPeriod(card).getContents();
        var rendered=dictionary.get(text.getKey()).getAsString().formatted(text.getArgs());
        if (!expected.equals(rendered)) throw new AssertionError(rendered+" != "+expected);
        return rendered;
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        var path=Path.of(args[0]);
        for (String lang:List.of("ru_ru","en_us")) {
            var dictionary=JsonParser.parseString(Files.readString(path.resolve(lang+".json"))).getAsJsonObject();
            boolean ru=lang.equals("ru_ru");
            label(dictionary,-1,ru?"Период 2 · без изменений, 10 %":"Period 2 · unchanged at 10 %");
            for (int value:new int[]{0,5,11,100})
                label(dictionary,value*100,(ru?"Период 2 · назначено ":"Period 2 · scheduled rate ")+value+" %");
        }
        System.out.println("PASS tax label checks=10 languages=ru_ru,en_us");
    }
}
