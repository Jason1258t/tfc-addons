package frontier.devtest;

import frontier.LandSurvey;
import frontier.Territory;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import static frontier.devtest.SupplyTest.*;

/** Pre-existing private goods, corrected footprint and a stale editor on the same saved world. */
final class SurveyProbe {
    private static final BlockPos SITE=BASE.offset(28,0,13);
    private static void reject(Runnable op) {
        try { op.run(); } catch (IllegalArgumentException denied) { return; }
        throw new AssertionError("survey accepted an invalid change");
    }
    static String seed() {
        var c=context();
        level.setBlock(SITE,Blocks.CHEST.defaultBlockState(),3);
        chest(SITE).setItem(0,new ItemStack(Items.STICK,7));
        chest(SITE).setChanged();
        var rows=LandSurvey.scan(c,SITE.west(),SITE.east(),false);
        require(rows.size()==1 && rows.getFirst().use()==LandSurvey.Use.STORAGE,"detect chest");
        var f=rows.getFirst();
        var corrected=LandSurvey.revise(c,f.id(),f.version(),SITE.west(),SITE.east(),LandSurvey.Use.MILL);
        reject(()->LandSurvey.revise(c,f.id(),f.version(),SITE,SITE,LandSurvey.Use.STORAGE));
        reject(()->LandSurvey.revise(c,f.id(),corrected.version(),SITE.east(),SITE.east(),LandSurvey.Use.PRIVATE));
        reject(()->LandSurvey.revise(c,f.id(),corrected.version(),SITE,BASE.offset(32,0,13),LandSurvey.Use.PRIVATE));
        return verify();
    }
    static String verify() {
        var c=context();
        var data=LandSurvey.get(level);
        var f=data.at(SITE);
        require(f!=null && f.reviewed() && f.version()==2 && f.use()==LandSurvey.Use.MILL
                && f.equals(data.at(SITE.west())) && f.equals(data.at(SITE.east())),"lost edit");
        var land=Territory.get(level);
        reject(()->land.reserve(c.town().id(),OWNER,Territory.Kind.STORAGE,List.of(SITE.east())));
        require(land.at(SITE)==null && chest(SITE).countItem(Items.STICK)==7
                && chest(SITE).getPersistentData().isEmpty(),"survey changed title or inventory");
        return " survey="+f.id()+" corrected=MILL width=3 revision=2 goods=7 title=unchanged";
    }
}
