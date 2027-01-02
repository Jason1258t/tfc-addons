package ie.extras.basin;

import java.nio.file.Path;
import java.util.zip.ZipFile;
import static ie.extras.basin.LiquidHeatProvenance.*;

/** Source-only stand-alone fixture; no Minecraft boot, no magic mocked runtime PASS. */
public final class LiquidHeatProvenanceTest {
    private static int count;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + (++count) + " " + name);
    }
    public static void main(String[] args) throws Exception {
        var p = new LiquidHeatProvenance();
        check(p.validHeat(NORMAL, 24, true)==NONE, "visible state without actual hook never grants heat");
        check(p.consumed(NORMAL,24,true) && p.validHeat(NORMAL,24,true)==NORMAL, "successful normal consumption marks only normal");
        check(p.validHeat(SUPER,24,true)==NONE, "mismatching visible state never upgrades heat");
        check(p.validHeat(NORMAL,24,false)==NONE, "native or creative heat falls back unchanged");
        check(!p.tickStart(NORMAL,24,true)&&p.validHeat(NORMAL,23,true)==NORMAL, "positive residual after tank empties stays proven");
        check(!p.tickStart(NORMAL,23,true)&&p.validHeat(NORMAL,22,true)==NORMAL, "residual receives normal countdown");
        check(p.tickStart(NORMAL,23,true)&&p.validHeat(NORMAL,23,true)==NONE, "unproven stalled countdown invalidates marker");
        p.consumed(SUPER,36,true);
        check(p.validHeat(SUPER,36,true)==SUPER && p.validHeat(NORMAL,36,true)==NONE, "new actual super burn updates marker");
        check(p.validHeat(SUPER,37,true)==NONE, "external extension cannot borrow old provenance");
        p.consumed(SUPER,36,true); p.tickStart(SUPER,36,true);
        check(p.invalidateIfNeeded(SUPER,35,false)&&p.validHeat(SUPER,35,true)==NONE, "native/creative transition invalidates old marker");
        p.consumed(NORMAL,24,true);
        check(p.invalidateIfNeeded(SUPER,23,true)&&p.validHeat(NORMAL,23,true)==NONE, "state divergence clears old marker");
        p.consumed(NORMAL,1,true);
        check(p.validHeat(NORMAL,0,true)==NONE && p.tickStart(NONE,0,true), "expiration clears residual");
        p.consumed(SUPER,10000,true); p.tickStart(SUPER,10000,true);
        check(p.validHeat(SUPER,9999,true)==SUPER, "cap/no new fluid preserves previous earned heat only");
        p.consumed(SUPER,10001,true);
        check(p.validHeat(SUPER,10001,true)==NONE, "out of range burn fails closed");
        p.consumed(NORMAL,24,true); p.tickStart(NORMAL,24,true);
        Saved saved=p.save(NORMAL,23,true);
        check(saved!=null&&saved.remaining()==23&&saved.schema()==SCHEMA, "save exact current residual");
        var restored=new LiquidHeatProvenance(); restored.restore(saved,NORMAL,23,true);
        check(restored.validHeat(NORMAL,23,true)==NORMAL&&!restored.tickStart(NORMAL,23,true)&&restored.validHeat(NORMAL,22,true)==NORMAL, "cold restore proven residual and next tick");
        restored.restore(new Saved(99,NORMAL,23),NORMAL,23,true);
        check(restored.validHeat(NORMAL,23,true)==NONE, "unknown schema ignored");
        restored.restore(new Saved(SCHEMA,9,23),9,23,true);
        check(restored.validHeat(9,23,true)==NONE, "invalid mode ignored");
        restored.restore(saved,NORMAL,24,true);
        check(restored.validHeat(NORMAL,24,true)==NONE, "changed saved burn ignored");
        restored.restore(saved,SUPER,23,true);
        check(restored.validHeat(SUPER,23,true)==NONE, "mismatching saved state ignored");
        restored.restore(saved,NORMAL,23,false);
        check(restored.validHeat(NORMAL,23,true)==NONE, "saved native/creative ignored");
        restored.restore(null,NORMAL,23,true);
        check(restored.validHeat(NORMAL,23,true)==NONE, "legacy world without marker fails closed");
        check(restored.save(NORMAL,23,true)==null, "absence does not write proof");
        check(restored.consumed(SUPER,36,true)&&restored.validHeat(SUPER,36,true)==SUPER, "legacy resumes only after actual new consumption");
        check(args.length==3, "exact ABI jars supplied");
        var required=ClfCompatibilityFingerprint.Required.values();
        String[] jars={args[0],args[1],args[1],args[2]};
        for (int i=0;i<required.length;i++) {
            var r=required[i];
            try (var jar=new ZipFile(Path.of(jars[i]).toFile())) {
                var entry=jar.getEntry(r.resource);
                byte[] bytes=jar.getInputStream(entry).readAllBytes();
                check(r.matches(r.version,bytes),r.name()+" exact reviewed raw class fingerprint");
                check(!r.matches("unsupported",bytes),r.name()+" version mismatch disables hook");
                bytes[bytes.length-1]^=1;
                check(!r.matches(r.version,bytes),r.name()+" altered same-version class disables hook");
                check(!r.matches(r.version,null),r.name()+" absent class disables hook");
            }
        }
    }
}
