package frontier;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
/** Fixed bounded policy, dayTime chooses phase and gameTime bounds retries. */
public final class ResidentRoutinePolicy {
 public enum Activity { FOOD, WORK, MARKET, LEISURE, REST }
 public enum State { UNOBSERVED, MOVING, ARRIVED, NO_DESTINATION, NO_FOOD, UNREACHABLE, UNKNOWN_ENTITY, UNLOADED, NO_PLAYER, PAUSED }
 public enum Food { UNCONFIGURED, UNKNOWN, EMPTY, AVAILABLE }
 public record Phase(Activity activity,int index,long day){}
 private record Window(Activity activity,int until){}
 /** Do not start a new supper after the last meal break of the day. */
 boolean acceptsMeal(Phase phase) {
  if(phase.activity()==Activity.FOOD)return true;
  return phase.activity()==Activity.WORK && phase.index()+1<windows.size()
          && windows.get(phase.index()+1).activity()==Activity.FOOD;
 }
 public record Retry(Phase phase,int requests,long nextAt) {
  public Retry {if(requests<0||nextAt<0)throw new IllegalArgumentException("invalid retry");}
 }
 private final List<Window> windows; public final int retryTicks,maxRequests,maxRouteDistance,playerRadius; public static final int TRAVEL_TIMEOUT_TICKS=600;
 private static volatile ResidentRoutinePolicy instance;
 private ResidentRoutinePolicy(List<Window>w,int retry,int max,int distance,int radius){windows=List.copyOf(w);retryTicks=retry;maxRequests=max;maxRouteDistance=distance;playerRadius=radius;}
 public static ResidentRoutinePolicy get(){var p=instance;if(p!=null)return p;synchronized(ResidentRoutinePolicy.class){if(instance!=null)return instance;try(var in=ResidentRoutinePolicy.class.getResourceAsStream("/data/frontier/settlement/routines.json")){
  if(in==null)throw new IllegalArgumentException("missing routines");var o=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();if(!"frontier-resident-routine/v1".equals(o.get("schema").getAsString()))throw new IllegalArgumentException("schema");
  int retry=o.get("retryTicks").getAsInt(),max=o.get("maxRequestsPerPhase").getAsInt(),distance=o.get("maxRouteDistance").getAsInt(),radius=o.get("playerRadius").getAsInt();if(retry<40||retry>1200||max<1||max>5||distance<1||distance>64||radius<1||radius>128)throw new IllegalArgumentException("routine bounds");
  List<Window>w=new ArrayList<>();int last=0;for(var e:o.getAsJsonArray("phases")){var row=e.getAsJsonObject();int until=row.get("until").getAsInt();if(until<=last||until>24000||w.size()>=16)throw new IllegalArgumentException("window");w.add(new Window(Activity.valueOf(row.get("activity").getAsString()),until));last=until;}if(last!=24000||w.stream().noneMatch(x->x.activity==Activity.REST))throw new IllegalArgumentException("incomplete day");return instance=new ResidentRoutinePolicy(w,retry,max,distance,radius);
 }catch(java.io.IOException e){throw new IllegalStateException(e);}}}
 public Phase phase(long dayTime){int time=(int)Math.floorMod(dayTime,24000);for(int i=0;i<windows.size();i++){var w=windows.get(i);if(time<w.until)return new Phase(w.activity,i,Math.floorDiv(dayTime,24000));}throw new IllegalStateException();}
 public Retry retry(Phase phase,Retry previous,long now){return previous!=null&&phase.equals(previous.phase)?previous:new Retry(phase,0,Math.max(0,now));}
 public boolean mayRequest(Retry retry,long now){return retry.requests<maxRequests&&now>=retry.nextAt;}
 public Retry requested(Retry retry,long now){return new Retry(retry.phase,retry.requests+1,now>Long.MAX_VALUE-retryTicks?Long.MAX_VALUE:now+retryTicks);}
}
