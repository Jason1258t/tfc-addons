package ie.extras.basin;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Reviewed ABI bytes, not just version names: same-version incompatible forks disable both optional hooks. */
public final class ClfCompatibilityFingerprint {
    private ClfCompatibilityFingerprint() {}
    public enum Required {
        CREATE("create", "6.0.10", "com/simibubi/create/content/processing/burner/BlazeBurnerBlockEntity.class",
                "44534fce53d9ca25d8a3e01d47f75e6bebd8f2db96343c937cb94028ec427388"),
        WOODENCOG("woodencog", "1.2.18", "net/chauvedev/woodencog/mixin/heat/MixinBlazeBurnerBlockEntity.class",
                "d35926b64eef1eb7a3134472b9e3099a83a706dc2d8082ddbc758dcf83768bbb"),
        WOODENCOG_UTIL("woodencog", "1.2.18", "net/chauvedev/woodencog/utils/CogUtil.class",
                "29546e5d2406e0f524eabe9bad512fdb1614e5df3f39e87cf77d598e6180ed8f"),
        CLF("createliquidfuel", "3.0.0-1.21.1", "com/forsteri/createliquidfuel/core/BurnerStomachHandler.class",
                "ed41e054804447c323ca357a751c7d9546463fe51da1113b5d0b3ad3286e74e8");
        public final String id, version, resource, sha256;
        Required(String id, String version, String resource, String sha256) {
            this.id=id; this.version=version; this.resource=resource; this.sha256=sha256;
        }
        public boolean matches(String actualVersion, byte[] classBytes) {
            if (!version.equals(actualVersion) || classBytes == null) return false;
            try {
                return sha256.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(classBytes)));
            } catch (NoSuchAlgorithmException e) {
                return false;
            }
        }
    }
}
