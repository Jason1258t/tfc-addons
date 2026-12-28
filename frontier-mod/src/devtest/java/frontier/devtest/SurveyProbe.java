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
    private static final BlockPos ROW=BASE.offset(28,0,15);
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
        for (var p:List.of(ROW.west(),ROW,ROW.east())) level.setBlock(p,Blocks.BARREL.defaultBlockState(),3);
        var merged=LandSurvey.scan(c,ROW.west(),ROW.east(),false);
        require(merged.size()==1 && merged.getFirst().traces().size()==3,"expected adjacent storage");
        var old=merged.getFirst();
        reject(()->LandSurvey.revise(c,old.id(),old.version(),ROW,SITE,LandSurvey.Use.WORKSHOP));
        require(old.equals(LandSurvey.get(level).at(ROW.east())),"partial split after conflict");
        LandSurvey.revise(c,old.id(),old.version(),ROW,ROW,LandSurvey.Use.WORKSHOP);
        require(LandSurvey.scan(c,ROW.west(),ROW.east(),false).isEmpty(),"scan duplicated a split");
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
        var middle=data.at(ROW);
        var left=data.at(ROW.west());
        var right=data.at(ROW.east());
        require(middle.reviewed() && middle.use()==LandSurvey.Use.WORKSHOP && middle.version()==2
                && !left.reviewed() && !right.reviewed() && !left.id().equals(right.id()),"split lost");
        for (var p:List.of(ROW.west(),ROW,ROW.east()))
            reject(()->land.reserve(c.town().id(),OWNER,Territory.Kind.STORAGE,List.of(p)));
        return " survey="+f.id()+" corrected=MILL width=3 revision=2 goods=7 title=unchanged"
                +" split="+middle.id()+" protected=3 review=2";
    }
}
