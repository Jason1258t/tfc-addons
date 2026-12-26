package frontier;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
public final class SettlementRoles {
    private static volatile SettlementRoles instance;
    private final Map<String,String> labels;
    public final int dailyWageSpur, homeGraceTicks, maxUnpaidDays, applicantIntervalTicks, applicantWaitTicks;
    private SettlementRoles(Map<String,String> values,int wage,int grace,int unpaid,int interval,int wait){labels=Map.copyOf(values);dailyWageSpur=wage;homeGraceTicks=grace;maxUnpaidDays=unpaid;applicantIntervalTicks=interval;applicantWaitTicks=wait;}
    public static SettlementRoles get(){
        var r=instance;if(r!=null)return r;
        synchronized(SettlementRoles.class){if(instance!=null)return instance;
            try(var in=SettlementRoles.class.getResourceAsStream("/data/frontier/settlement/roles.json")){
                if(in==null)throw new IllegalStateException("missing roles");
                var root=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                if(!"frontier-settlement-roles/v1".equals(root.get("schema").getAsString()))throw new IllegalArgumentException("schema");
                int wage=root.get("dailyWageSpur").getAsInt(),grace=root.get("homeGraceTicks").getAsInt();
                int unpaid=root.get("maxUnpaidDays").getAsInt(),interval=root.get("applicantIntervalTicks").getAsInt(),wait=root.get("applicantWaitTicks").getAsInt();
            if(wage!=64||grace!=24000||unpaid!=2||interval!=1200||wait!=24000)throw new IllegalArgumentException("unsupported settlement policy");
                Map<String,String> labels=new LinkedHashMap<>();
                for(var row:root.getAsJsonArray("roles")){var o=row.getAsJsonObject();String id=o.get("id").getAsString(), label=o.get("label").getAsString();if(!id.matches("[a-z_]{1,32}")||label.isBlank()||labels.putIfAbsent(id,label)!=null)throw new IllegalArgumentException("role");}
                if(labels.isEmpty()||labels.size()>16)throw new IllegalArgumentException("roles");return instance=new SettlementRoles(labels,wage,grace,unpaid,interval,wait);
            }catch(java.io.IOException e){throw new IllegalStateException(e);}
        }
    }
    public boolean contains(String id){return labels.containsKey(id);}
    public Map<String,String> labels(){return labels;}
}
