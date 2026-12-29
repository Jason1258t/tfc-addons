package frontier;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Check the exact file delivered by Forge. No repair, canonicalization or worker code execution. */
final class HomeWorkerChecks {
    private static int trip(int out,int back) {
        return out<0 || back<0 ? -1 : out+back;
    }

    private static String answers() {
        int[][] paths={{0,0,0,0},{0,0,0,1},{7,9,10,5},{11,1,4,8},{3,8,4,8},{2,3,-1,2},
                {-1,6,1,1},{3,3,2,-1},{8,8,1,1},{8,8,1,1},{8,8,1,1},{25,3,4,23}};
        var result=new StringBuilder();
        for (int i=0;i<paths.length;i++) {
            var p=paths[i];
            boolean yes=HomeRelocation.accepts(i!=8,i!=9,i==10,trip(p[0],p[1]),trip(p[2],p[3]));
            result.append(yes?'Y':'N');
        }
        return "\"" + result + "\"";
    }

    private static String reserve() {
        if (SettlementRoles.get().dailyWageSpur!=64) throw new AssertionError("Revisit release rate");
        int[][] cases={{0,1,63},{1,0,64},{1,1,64},{1,1,127},{1,1,128},{2,0,191},{15,1,999},{31,1,2047}};
        var result=new java.util.StringJoiner(",", "[", "]");
        for (var row:cases) {
            long cost=SettlementRoster.required(row[0]+row[1]);
            result.add("["+cost+","+Math.max(0,cost-row[2])+"]");
        }
        return result.toString();
    }

    private static boolean matches(String actual,String expected) {
        // Preserve the receipt bytes. Permit JSON whitespace only between complete tokens.
        String ws="[ \\t\\r\\n]*+";
        var token=Pattern.compile("\"[YN]+\"|[0-9]+|[\\[\\],]").matcher(expected);
        var pattern=new StringBuilder(ws);
        while (token.find()) pattern.append(Pattern.quote(token.group())).append(ws);
        return actual.matches(pattern.toString());
    }

    public static void main(String[] args) throws Exception {
        if (args.length==0) {
            for (var expected:new String[]{answers(),reserve()}) {
                if (!matches(expected,expected) || !matches(expected+"\n",expected)
                        || !matches(expected.replace(",",", \n"),expected)
                        || matches(expected+"0",expected) || matches(expected.substring(1),expected)
                        || matches(expected.replaceFirst("Y|6","$0 "),expected)
                        || matches(expected.replaceFirst("Y|6","X"),expected))
                    throw new AssertionError("File boundary checks");
            }
            System.out.println("PASS local parser controls only, no worker input");
            return;
        }
        var expected=switch(args[0]) {
            case "consent" -> answers();
            case "reserve" -> reserve();
            default -> throw new IllegalArgumentException("Expected consent or reserve");
        };
        var file=Path.of(args[1]);
        if (!Files.isRegularFile(file)) throw new AssertionError("Unexpected delivery");
        var bytes=Files.readAllBytes(file);
        var sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!sha.equals(args[2])) throw new AssertionError("Receipt hash mismatch "+sha);
        if (!matches(new String(bytes,StandardCharsets.US_ASCII),expected)) throw new AssertionError("Answer mismatch "+sha);
        System.out.println("PASS "+args[0]+" bytes="+bytes.length+" sha256="+sha);
    }
}
