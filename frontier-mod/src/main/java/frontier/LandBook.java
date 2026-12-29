package frontier;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The server takes the core and the dimension from the open menu. No world data comes from the client. */
@EventBusSubscriber(modid=Frontier.MOD_ID,bus=EventBusSubscriber.Bus.MOD)
public final class LandBook {
    public static final int R=10, SIDE=2*R+1;
    public static final UUID NONE=new UUID(0,0);
    public enum Action {
        READ, INSPECT, FOUND, SCAN, REVISE, QUOTE, START, PAUSE, RESUME, APPROVE, ABORT,
        ROAD, STORE, RECONCILE, DEMOLISH, CANCEL, FINISH, PREVIEW, PLAN, BOOK, WITHDRAW, YARD, UPGRADE, WALLET,
        ADVANCE_REVIEW, ADVANCE, KITCHENS, REMOVE_COUNTER, MARK_COUNTER, PERMIT_CANOPY, ACCEPT_CANOPY,
        CONNECT_BIN, DISCONNECT_BIN, DELIVERY_LIST, DELIVERY_SEND, DELIVERY_CANCEL,
        KEEPER_LIST, KEEPER_OPEN, KEEPER_HIRE, CONNECT_NETWORK, DISCONNECT_NETWORK, FIELD_FORECAST,
        SET_IRRIGATION, CLEAR_IRRIGATION, PANTRY_VISIT, CARE_LIST, CARE_QUOTE, CARE_ASSIGN, PLANT_QUOTE, PLANT_ASSIGN, CARE_STOP,
        DRILL_QUOTE, DRILL_ASSIGN, BUILD_QUOTE, BUILD_ASSIGN, BUILD_RETURN,
        FARM_LIST, FARM_QUOTE, FARM_BUY, FARM_CANCEL, FARM_TAX_VIEW, FARM_TAX_SET,
        FARM_TARGET_VIEW, FARM_TARGET_SET, HARVEST_STOP,
        DAIRY_LIST, DAIRY_QUOTE, DAIRY_ASSIGN, DAIRY_STAFF, DAIRY_OPEN, DAIRY_HIRE,
        CHEESE_LIST, CHEESE_QUOTE, CHEESE_ASSIGN, PEN_QUOTE, PEN_ASSIGN, PEN_STOP,
        MILK_LIST, MILK_QUOTE, MILK_ASSIGN, MILK_CANCEL
    }
    private LandBook() {}

    /** Receivers for one cheese batch take two or four buckets. Vats also take full transport barrels. */
    public static int milkChoice(int amount,boolean cart) {
        return switch (amount) {
            case 2000 -> cart?2:0;
            case 4000 -> cart?3:1;
            case 10000 -> cart?5:4;
            case 20000 -> cart?6:-1;
            case 30000 -> cart?7:-1;
            default -> -1;
        };
    }

    public static Request milkList(int menu,BlockPos core,UUID worker) {
        return NONE.equals(worker)?null:new Request(menu,Action.MILK_LIST,core,core,core,worker,0,0);
    }

    public static Request milkQuote(int menu,BlockPos core,UUID worker,BlockPos source,BlockPos receiver,
                                    int amount,boolean cart) {
        int choice=milkChoice(amount,cart);
        if (choice<0 || NONE.equals(worker) || source.equals(receiver) || core.equals(source) || core.equals(receiver))
            return null;
        return new Request(menu,Action.MILK_QUOTE,core,source,receiver,worker,0,choice);
    }

    public static Request milkRoute(int menu,BlockPos core,CompoundTag page) {
        if (!page.getBoolean("Success") || page.contains("Error") || !page.hasUUID("Worker")
                || !page.contains("Source",Tag.TAG_LONG) || !page.contains("Receiver",Tag.TAG_LONG)
                || !page.contains("Amount",Tag.TAG_INT) || !page.contains("Cart",Tag.TAG_BYTE)
                || page.getByte("Cart")!=0 && page.getByte("Cart")!=1
                || page.contains("Parking") && (!page.hasUUID("Parking") || NONE.equals(page.getUUID("Parking"))
                    || !page.getBoolean("Cart"))) return null;
        return milkQuote(menu,core,page.getUUID("Worker"),BlockPos.of(page.getLong("Source")),
                BlockPos.of(page.getLong("Receiver")),page.getInt("Amount"),page.getBoolean("Cart"));
    }

    public static boolean milkResult(Request quote,CompoundTag page,boolean assigned) {
        return milkResult(quote,page,assigned,page.hasUUID("Parking")?page.getUUID("Parking"):null);
    }

    /** Parking is the previous rack identity, not the new order. Never silently switch to chest barrels. */
    public static boolean milkResult(Request quote,CompoundTag page,boolean assigned,UUID parking) {
        if (parking==null?page.contains("Parking"):!page.hasUUID("Parking") || !parking.equals(page.getUUID("Parking")))
            return false;
        if (quote==null || !quote.equals(milkRoute(quote.menu(),quote.center(),page))
                || page.getString("Estimate").isBlank()) return false;
        return assigned?Action.MILK_ASSIGN.name().equals(page.getString("Action")) && !page.contains("Signature")
                && page.hasUUID("Order") && !NONE.equals(page.getUUID("Order"))
                && !page.getString("Phase").isBlank() && !page.getString("Status").isBlank()
                :Action.MILK_QUOTE.name().equals(page.getString("Action")) && !page.contains("Order")
                && page.contains("Signature",Tag.TAG_LONG) && page.getLong("Signature")!=0;
    }

    public static Request milkApproval(Request quote,CompoundTag page) {
        return milkApproval(quote,page,page.hasUUID("Parking")?page.getUUID("Parking"):null);
    }

    public static Request milkApproval(Request quote,CompoundTag page,UUID parking) {
        if (!milkResult(quote,page,false,parking)) return null;
        return new Request(quote.menu(),Action.MILK_ASSIGN,quote.center(),quote.first(),quote.last(),quote.id(),
                page.getLong("Signature"),quote.choice());
    }

    private static Request milkRecall(int menu,BlockPos core,UUID worker,CompoundTag page) {
        var route=milkRoute(menu,core,page);
        if (route==null || !route.id().equals(worker) || !page.hasUUID("Order") || NONE.equals(page.getUUID("Order"))
                || page.contains("Signature") || page.getString("Status").isBlank()) return null;
        return new Request(menu,Action.MILK_CANCEL,core,route.first(),route.last(),page.getUUID("Order"),0,route.choice());
    }

    public static Request milkCancel(int menu,BlockPos core,UUID worker,CompoundTag page) {
        var action=page.getString("Action");
        if ((!Action.MILK_LIST.name().equals(action) && !Action.MILK_ASSIGN.name().equals(action))
                || !"PICKUP".equals(page.getString("Phase"))) return null;
        return milkRecall(menu,core,worker,page);
    }

    public static boolean milkCancelled(Request cancel,UUID worker,CompoundTag page) {
        return cancel!=null && Action.MILK_CANCEL.name().equals(page.getString("Action"))
                && "CANCELLED".equals(page.getString("Phase"))
                && cancel.equals(milkRecall(cancel.menu(),cancel.center(),worker,page));
    }

    /** A and B are inclusive positions at hoof height. Preserve their order through the signature. */
    public static boolean penBounds(BlockPos first,BlockPos last) {
        return first.getY()==last.getY() && Math.abs((long)first.getX()-last.getX())<16
                && Math.abs((long)first.getZ()-last.getZ())<16;
    }

    public static Request penQuote(int menu,BlockPos first,BlockPos last,UUID worker,BlockPos receiver) {
        return penQuote(menu,first,last,worker,receiver,0);
    }

    public static Request penQuote(int menu,BlockPos first,BlockPos last,UUID worker,BlockPos receiver,int species) {
        if (!penBounds(first,last) || NONE.equals(worker) || species<0 || species>2) return null;
        return new Request(menu,Action.PEN_QUOTE,receiver,first,last,worker,0,species);
    }

    /** Old orders have no Species and only supported cows. An explicit unknown species has no valid order. */
    public static int milkSpecies(CompoundTag row) {
        if (!row.contains("Species")) return 0;
        int n=row.getInt("Species");
        return row.contains("Species",Tag.TAG_INT) && n>=0 && n<=2?n:-1;
    }

    private static boolean penDetails(CompoundTag page) {
        if (page.contains("Capacity") || page.contains("Low") || page.contains("Tap")) {
            try {DairyDestination.load(page).verify(BlockPos.of(page.getLong("Receiver")));}
            catch (RuntimeException invalid) {return false;}
        }
        return milkSpecies(page)>=0 && page.hasUUID("Worker") && !NONE.equals(page.getUUID("Worker"))
                && page.contains("First",Tag.TAG_LONG) && page.contains("Last",Tag.TAG_LONG)
                && page.contains("Work",Tag.TAG_LONG) && page.contains("Receiver",Tag.TAG_LONG)
                && page.contains("Cows",Tag.TAG_INT) && page.contains("Ready",Tag.TAG_INT)
                && page.getInt("Ready")>=0 && page.getInt("Ready")<=page.getInt("Cows");
    }

    private static boolean penMatches(Request request,CompoundTag page) {
        return request!=null && penDetails(page) && request.choice()==milkSpecies(page)
                && request.first().asLong()==page.getLong("First") && request.last().asLong()==page.getLong("Last")
                && request.center().asLong()==page.getLong("Receiver") && request.id().equals(page.getUUID("Worker"));
    }

    public static boolean penResult(Request quote,CompoundTag page,boolean assigned) {
        if (!penMatches(quote,page) || quote.action()!=Action.PEN_QUOTE || quote.revision()!=0
                || !penBounds(quote.first(),quote.last()) || !page.getBoolean("Success") || page.contains("Error")
                || page.getString("Estimate").isBlank()) return false;
        return assigned?Action.PEN_ASSIGN.name().equals(page.getString("Action")) && !page.contains("Signature")
                    && page.hasUUID("Pen") && !NONE.equals(page.getUUID("Pen"))
                :Action.PEN_QUOTE.name().equals(page.getString("Action")) && !page.contains("Pen")
                    && page.contains("Signature",Tag.TAG_LONG) && page.getLong("Signature")!=0;
    }

    public static Request penApproval(Request quote,CompoundTag page) {
        if (!penResult(quote,page,false)) return null;
        return new Request(quote.menu(),Action.PEN_ASSIGN,quote.center(),quote.first(),quote.last(),quote.id(),
                page.getLong("Signature"),quote.choice());
    }

    public static Request penStop(int menu,CompoundTag row) {
        if (!penDetails(row) || !row.hasUUID("Pen") || NONE.equals(row.getUUID("Pen"))
                || !row.contains("StopSignature",Tag.TAG_LONG) || row.getLong("StopSignature")==0) return null;
        var a=BlockPos.of(row.getLong("First"));
        var b=BlockPos.of(row.getLong("Last"));
        if (!penBounds(a,b)) return null;
        return new Request(menu,Action.PEN_STOP,BlockPos.of(row.getLong("Receiver")),a,b,row.getUUID("Worker"),
                row.getLong("StopSignature"),milkSpecies(row));
    }

    public static boolean penStopped(Request stop,CompoundTag row,CompoundTag page) {
        return stop!=null && stop.equals(penStop(stop.menu(),row)) && penMatches(stop,page)
                && Action.PEN_STOP.name().equals(page.getString("Action")) && page.getBoolean("Success")
                && !page.contains("Error") && !page.contains("Signature") && !page.getString("Estimate").isBlank()
                && page.hasUUID("Pen") && row.getUUID("Pen").equals(page.getUUID("Pen"))
                && row.getLong("Work")==page.getLong("Work");
    }

    public static ListTag dairyAnimals(CompoundTag page,UUID worker) {
        var animals=new ListTag();
        if (!NONE.equals(worker)) for (var entry:page.getList("Animals",Tag.TAG_COMPOUND)) {
            var animal=(CompoundTag)entry;
            if (animal.hasUUID("Worker") && animal.getUUID("Worker").equals(worker) && milkSpecies(animal)>=0)
                animals.add(animal);
        }
        return animals;
    }

    public static int milkCapacity(CompoundTag row) {
        if (!row.contains("Capacity")) return 4000;
        if (!row.contains("Capacity",Tag.TAG_INT)) return 0;
        int n=row.getInt("Capacity");
        return n==DairyPens.BATCH || DairyDestination.vatCapacity(n)?n:0;
    }

    public static boolean milkRoom(CompoundTag row) {
        int n=row.getInt("Milk");
        return row.contains("Milk",Tag.TAG_INT) && n>=0 && n%1000==0 && n<=milkCapacity(row)-1000;
    }

    /** New pen: unassigned barrels. Single trip: only the barrel assigned to this worker and species. */
    public static ListTag dairyBarrels(CompoundTag page,UUID worker,int species) {
        var result=new ListTag();
        if (species<0 || species>2) return result;
        var used=new java.util.HashSet<Long>();
        Long assigned=null;
        for (var entry:page.getList("Pens",Tag.TAG_COMPOUND)) {
            var pen=(CompoundTag)entry;
            if (!pen.contains("Receiver",Tag.TAG_LONG)) continue;
            long pos=pen.getLong("Receiver");
            used.add(pos);
            if (!NONE.equals(worker) && pen.hasUUID("Worker") && worker.equals(pen.getUUID("Worker"))
                    && milkSpecies(pen)==species) {
                if (assigned!=null) return result;
                assigned=pos;
            }
        }
        for (var entry:page.getList("Barrels",Tag.TAG_COMPOUND)) {
            var barrel=(CompoundTag)entry;
            if (!barrel.contains("Pos",Tag.TAG_LONG) || !barrel.contains("Milk",Tag.TAG_INT)) continue;
            long pos=barrel.getLong("Pos");
            if (NONE.equals(worker)?used.contains(pos):assigned==null || assigned!=pos) continue;
            int milk=barrel.getInt("Milk");
            boolean empty=milk==0 && (!barrel.contains("Species")
                    || barrel.contains("Species",Tag.TAG_INT) && barrel.getInt("Species")==-1);
            if (empty || milk>=0 && milkSpecies(barrel)==species) result.add(barrel);
        }
        return result;
    }

    public static Request dairyList(int menu,BlockPos core) {
        return new Request(menu,Action.DAIRY_LIST,core,core,core,NONE,0,0);
    }

    /** The work chest identifies one vacancy. The server resolves and pins its actual worker. */
    public static Request dairyQuote(int menu,BlockPos core,BlockPos work,UUID animal,BlockPos receiver) {
        return new Request(menu,Action.DAIRY_QUOTE,core,work,receiver,animal,0,0);
    }

    public static boolean dairyResult(Request quote,CompoundTag page,boolean assigned) {
        if (quote==null || quote.action()!=Action.DAIRY_QUOTE || quote.choice()!=0 || quote.revision()!=0
                || !page.getBoolean("Success") || page.contains("Error") || page.getString("Estimate").isBlank()
                || !page.hasUUID("Worker") || NONE.equals(page.getUUID("Worker"))
                || !page.hasUUID("Animal") || !page.getUUID("Animal").equals(quote.id()) || NONE.equals(quote.id())
                || !page.contains("Work",Tag.TAG_LONG) || page.getLong("Work")!=quote.first().asLong()
                || !page.contains("Receiver",Tag.TAG_LONG) || page.getLong("Receiver")!=quote.last().asLong()
                || milkSpecies(page)<0 || !milkRoom(page) || !page.contains("Portion",Tag.TAG_INT) || page.getInt("Portion")!=1000) return false;
        return assigned?Action.DAIRY_ASSIGN.name().equals(page.getString("Action")) && page.hasUUID("Order")
                    && !NONE.equals(page.getUUID("Order")) && !page.contains("Signature")
                :Action.DAIRY_QUOTE.name().equals(page.getString("Action")) && !page.contains("Order")
                    && page.contains("Signature",Tag.TAG_LONG) && page.getLong("Signature")!=0;
    }

    public static Request dairyApproval(Request quote,CompoundTag page) {
        if (!dairyResult(quote,page,false)) return null;
        return new Request(quote.menu(),Action.DAIRY_ASSIGN,quote.center(),quote.first(),quote.last(),
                quote.id(),page.getLong("Signature"),0);
    }

    public static int targetChoice(int batches,int limit) {
        if (batches==0 && limit==0) return 0;
        if (batches<1 || batches>16 || limit<1 || limit>999)
            throw new IllegalArgumentException("Задайте 1–16 варок и 1–999 spur или отключите пополнение");
        return 1000*batches+limit;
    }
    /** A view can offer the signature form only for a complete, current list. Server rechecks on submit. */
    public static UUID galleryToken(CompoundTag page) {
        if (!"YARD".equals(page.getString("Action")) || !page.getBoolean("Success")
                || !page.getBoolean("Yard") || page.getBoolean("Registered") || page.contains("Error")
                || !page.contains("Issues",net.minecraft.nbt.Tag.TAG_INT) || page.getInt("Issues")!=0
                || !page.hasUUID("GalleryToken")) return NONE;
        long[] slots=page.getLongArray("Gallery");
        if (slots.length!=8 || java.util.Arrays.stream(slots).distinct().count()!=8) return NONE;
        return page.getUUID("GalleryToken");
    }
    /** A connected tank may offer a second, independent choice on the same single-use inspection. */
    public static Request deviceRequest(int menu,CompoundTag card,boolean irrigation) {
        if (!card.contains("Pos",Tag.TAG_LONG) || !card.contains("Anchor",Tag.TAG_LONG)
                || !card.hasUUID("Town") || !card.contains("Enable",Tag.TAG_BYTE)
                || !card.contains("Signature",Tag.TAG_LONG) || card.getLong("Signature")==0) return null;
        Action action;
        if (irrigation) {
            if (card.getBoolean("Enable") || !card.getBoolean("CanDesignate")
                    || !card.contains("Dedicated",Tag.TAG_BYTE)) return null;
            action=card.getBoolean("Dedicated")?Action.CLEAR_IRRIGATION:Action.SET_IRRIGATION;
        } else action=card.getBoolean("Enable")?Action.CONNECT_NETWORK:Action.DISCONNECT_NETWORK;
        var pos=BlockPos.of(card.getLong("Pos"));
        return new Request(menu,action,pos,pos,BlockPos.of(card.getLong("Anchor")),card.getUUID("Town"),
                card.getLong("Signature"),0);
    }
    /** Two inclusive percentages in the existing choice field. */
    public record Moisture(int low,int high) {
        public static final List<Integer> STEPS=List.of(-10,-1,1,10);
        public Moisture {
            if (low<0 || high>100 || low>high) throw new IllegalArgumentException("Проверьте границы влажности");
        }
        public Moisture move(boolean minimum,int by) {
            return minimum?new Moisture(Math.clamp((long)low+by,0,high),high)
                    :new Moisture(low,Math.clamp((long)high+by,low,100));
        }
        public int pack() {return low*101+high;}
    }

    /** A and B bound the search. Only the exact beds listed in the estimate are part of the order. */
    public static boolean careCoverage(CompoundTag page) {
        if (!page.contains("First",Tag.TAG_LONG) || !page.contains("Last",Tag.TAG_LONG)
                || !page.contains("Gaps",Tag.TAG_INT) || !page.contains("Outside",Tag.TAG_INT)) return false;
        var a=BlockPos.of(page.getLong("First"));
        var b=BlockPos.of(page.getLong("Last"));
        int dx=Math.abs(a.getX()-b.getX()),dz=Math.abs(a.getZ()-b.getZ());
        if (dx>8 || dz>8 || a.getY()!=b.getY()) return false;
        var beds=page.getLongArray("CareBeds");
        int gaps=page.getInt("Gaps"),outside=page.getInt("Outside");
        if (beds.length==0 || beds.length>WaterPlan.LIMIT || gaps<0 || outside<0
                || (long)gaps+outside+beds.length!=(dx+1)*(dz+1)) return false;
        var seen=new java.util.HashSet<Long>();
        for (long value:beds) {
            var bed=BlockPos.of(value);
            if (!seen.add(value) || bed.getY()!=a.getY()
                    || bed.getX()<Math.min(a.getX(),b.getX()) || bed.getX()>Math.max(a.getX(),b.getX())
                    || bed.getZ()<Math.min(a.getZ(),b.getZ()) || bed.getZ()>Math.max(a.getZ(),b.getZ())) return false;
        }
        return true;
    }

    /** Sign only a complete estimate returned on this page. The offer itself stays on the server. */
    public static Request careApproval(int menu,CompoundTag page) {
        if (!page.getBoolean("Success") || !Action.CARE_QUOTE.name().equals(page.getString("Action"))
                || page.contains("Error") || page.getLong("Signature")==0 || page.getString("Estimate").isBlank()
                || !page.hasUUID("Farmer") || !page.contains("Valve",Tag.TAG_LONG) || !page.contains("Work",Tag.TAG_LONG)
                || !careCoverage(page) || !page.contains("Bounds",Tag.TAG_INT)) return null;
        int bounds=page.getInt("Bounds");
        if (!FieldLayout.valid(page.getInt("Layout")) || bounds<0 || bounds/101>bounds%101) return null;
        return new Request(menu,Action.CARE_ASSIGN,BlockPos.of(page.getLong("Valve")),BlockPos.of(page.getLong("First")),
                BlockPos.of(page.getLong("Last")),page.getUUID("Farmer"),page.getLong("Signature"),FieldLayout.pack(page.getInt("Layout"),bounds));
    }

    public static final BlockPos DRY_FIELD=new BlockPos(0,-2048,0);
    public static final int PLANT_CYCLES=FarmPlan.MAX_CYCLES,PLANT_BEDS=FarmPlan.MAX_PLOTS;

    /** Inspection and forecast point to the same parcel. The server resolves the farmer and the beds. */
    static final int GRAIN_FIRST=32,SURPLUS=64;
    static boolean surplus(int choice) { return (choice & SURPLUS)!=0; }
    static int harvests(int choice) { return choice & ~(GRAIN_FIRST|SURPLUS); }
    static boolean grainFirst(int choice) { return (choice & GRAIN_FIRST)!=0; }

    /** Stop only the repeating harvest on the inspected column. The map may be one level above or below the soil. */
    public static Request stopHarvest(int menu,BlockPos center,CompoundTag inspect) {
        var card=inspect.getCompound("FieldCare");
        if (!Action.INSPECT.name().equals(inspect.getString("Action")) || !inspect.getBoolean("Success")
                || inspect.contains("Error") || inspect.contains("Decree") || !inspect.getBoolean("Field")
                || !inspect.hasUUID("Parcel") || !inspect.contains("Version",Tag.TAG_LONG)
                || !card.contains("Pos",Tag.TAG_LONG) || !card.hasUUID("CareOrder")
                || !card.hasUUID("HarvestOrder") || NONE.equals(card.getUUID("HarvestOrder"))
                || !card.contains("HarvestSoil",Tag.TAG_LONG) || !card.getBoolean("CanStop")
                || card.getLong("HarvestDue")<=0 || !card.contains("Finish",Tag.TAG_STRING) || !card.getString("Finish").isEmpty()
                || !card.contains("HarvestSignature",Tag.TAG_LONG) || card.getLong("HarvestSignature")==0) return null;
        var pos=BlockPos.of(card.getLong("Pos"));
        var soil=BlockPos.of(card.getLong("HarvestSoil"));
        if (soil.getX()!=pos.getX() || soil.getZ()!=pos.getZ() || Math.abs(soil.getY()-pos.getY())>1) return null;
        return new Request(menu,Action.HARVEST_STOP,center,soil,soil,card.getUUID("HarvestOrder"),card.getLong("HarvestSignature"),0);
    }

    public static boolean harvestStopped(Request stop,CompoundTag page) {
        return stop!=null && stop.action()==Action.HARVEST_STOP && Action.HARVEST_STOP.name().equals(page.getString("Action"))
                && page.getBoolean("Success") && !page.contains("Error") && page.hasUUID("Order") && stop.id().equals(page.getUUID("Order"))
                && page.contains("Pos",Tag.TAG_LONG) && stop.first().asLong()==page.getLong("Pos");
    }

    public static Request plantQuote(int menu,BlockPos center,CompoundTag field,int cycles) {
        return plantQuote(menu,center,field,cycles,false);
    }

    public static Request plantQuote(int menu,BlockPos center,CompoundTag field,int cycles,boolean preferGrain) {
        return plantQuote(menu,center,field,cycles,preferGrain,false);
    }

    public static Request plantQuote(int menu,BlockPos center,CompoundTag field,int cycles,boolean preferGrain,boolean surplus) {
        String action=field.getString("Action");
        var care=field.getCompound("FieldCare");
        if (!field.getBoolean("Success") || field.contains("Error") || field.contains("Decree")
                || !field.hasUUID("Parcel") || !field.contains("Version",Tag.TAG_LONG)
                || !care.contains("Pos",Tag.TAG_LONG) || cycles<1 || cycles>PLANT_CYCLES) return null;
        if (Action.INSPECT.name().equals(action)) {
            if (!field.getBoolean("Field")) return null;
        } else if (!Action.FIELD_FORECAST.name().equals(action) || !field.contains("Pos",Tag.TAG_LONG)
                || field.getLong("Pos")!=care.getLong("Pos")) return null;
        var pos=BlockPos.of(care.getLong("Pos"));
        return new Request(menu,Action.PLANT_QUOTE,center,pos,pos,field.getUUID("Parcel"),field.getLong("Version"),cycles|(preferGrain?GRAIN_FIRST:0)|(surplus?SURPLUS:0));
    }

    public static boolean plantResult(Request preview,CompoundTag page,boolean assigned) {
        if (preview==null || preview.action()!=Action.PLANT_QUOTE || !page.getBoolean("Success") || page.contains("Error")
                || !page.hasUUID("Parcel") || !preview.id().equals(page.getUUID("Parcel"))
                || !page.contains("Version",Tag.TAG_LONG) || preview.revision()!=page.getLong("Version")
                || !page.contains("Pos",Tag.TAG_LONG) || preview.first().asLong()!=page.getLong("Pos")
                || !page.contains("Work",Tag.TAG_LONG) || page.getString("Estimate").isBlank()
                || !page.contains("Beds",Tag.TAG_INT) || page.getInt("Beds")<1 || page.getInt("Beds")>PLANT_BEDS
                || !page.contains("Cycles",Tag.TAG_INT) || page.getInt("Cycles")!=harvests(preview.choice())
                || page.getBoolean("Surplus")!=surplus(preview.choice())
                || page.getBoolean("PreferGrain")!=grainFirst(preview.choice())
                || harvests(preview.choice())<1 || harvests(preview.choice())>PLANT_CYCLES) return false;
        String action=page.getString("Action");
        return assigned?Action.PLANT_ASSIGN.name().equals(action) && page.hasUUID("Order") && !page.contains("Signature")
                :Action.PLANT_QUOTE.name().equals(action) && page.getLong("Signature")!=0 && !page.contains("Order");
    }

    public static Request plantApproval(Request preview,CompoundTag page) {
        if (!plantResult(preview,page,false)) return null;
        return new Request(preview.menu(),Action.PLANT_ASSIGN,preview.center(),preview.first(),preview.first(),
                preview.id(),page.getLong("Signature"),preview.choice());
    }

    /** Both operations start from an inspected field. The client never supplies a team or pass UUID. */
    public static Request drillQuote(int menu,BlockPos center,CompoundTag field,boolean harvest) {
        return drillQuote(menu,center,field,harvest,false);
    }

    static boolean drillHarvest(int choice) { return choice==1 || choice==(1|SURPLUS); }

    public static Request drillQuote(int menu,BlockPos center,CompoundTag field,boolean harvest,boolean surplus) {
        if (surplus && !harvest) return null;
        var care=field.getCompound("FieldCare");
        if (care.getInt("Layout")<33 || !FieldLayout.valid(care.getInt("Layout")) || !care.hasUUID("CareOrder")
                || care.getInt("Beds")!=6) return null;
        var point=plantQuote(menu,center,field,1);
        return point==null?null:new Request(menu,Action.DRILL_QUOTE,center,point.first(),point.last(),point.id(),
                point.revision(),(harvest?1:0)|(surplus?SURPLUS:0));
    }

    public static boolean drillResult(Request preview,CompoundTag page,boolean assigned) {
        if (preview==null || preview.action()!=Action.DRILL_QUOTE || preview.choice()!=0 && !drillHarvest(preview.choice())
                || !page.getBoolean("Success") || page.contains("Error") || !page.hasUUID("Parcel")
                || !preview.id().equals(page.getUUID("Parcel")) || !page.contains("Version",Tag.TAG_LONG)
                || page.getLong("Version")!=preview.revision() || !page.contains("Pos",Tag.TAG_LONG)
                || page.getLong("Pos")!=preview.first().asLong() || !page.contains("Work",Tag.TAG_LONG)
                || !page.contains("First",Tag.TAG_LONG) || !page.contains("Harvest",Tag.TAG_BYTE)
                || page.getBoolean("Harvest")!=drillHarvest(preview.choice()) || page.getInt("Beds")!=6
                || page.contains("Surplus") && !page.contains("Surplus",Tag.TAG_BYTE)
                || page.getByte("Surplus")!=(surplus(preview.choice())?1:0)
                || surplus(preview.choice()) && !page.getString("Crop").equals("cabbage")
                || !List.of("north","south").contains(page.getString("Heading"))
                || !List.of("barley","cabbage").contains(page.getString("Crop")) || page.getString("Estimate").isBlank()) return false;
        var first=BlockPos.of(page.getLong("First"));
        var dir="south".equals(page.getString("Heading"))?Direction.SOUTH:Direction.NORTH;
        int row=(preview.first().getZ()-first.getZ())*dir.getStepZ();
        if (row<0 || row>1 || Math.abs(preview.first().getX()-first.getX())>1 || Math.abs(preview.first().getY()-first.getY())>1
                || !page.contains("HorsePos",Tag.TAG_LONG) || page.getLong("HorsePos")!=first.above().asLong()
                || !page.contains("DrillPos",Tag.TAG_LONG) || page.getLong("DrillPos")!=first.above().relative(dir,-2).asLong()) return false;
        return assigned?Action.DRILL_ASSIGN.name().equals(page.getString("Action")) && page.hasUUID("Order") && !page.contains("Signature")
                :Action.DRILL_QUOTE.name().equals(page.getString("Action")) && page.getLong("Signature")!=0 && !page.contains("Order");
    }

    public static Request drillApproval(Request preview,CompoundTag page) {
        if (!drillResult(preview,page,false)) return null;
        return new Request(preview.menu(),Action.DRILL_ASSIGN,preview.center(),preview.first(),preview.first(),
                preview.id(),page.getLong("Signature"),preview.choice());
    }

    public static Request buildQuote(int menu,FieldLayout.Plan plan) {
        return plan.dry()?null:new Request(menu,Action.BUILD_QUOTE,plan.anchor(),plan.first(),plan.last(),NONE,0,plan.code());
    }

    public static boolean buildResult(Request quote,CompoundTag page,boolean assigned) {
        if (quote==null || quote.action()!=Action.BUILD_QUOTE || page==null || !page.getBoolean("Success")
                || page.contains("Error") || page.getInt("Layout")!=quote.choice() || !page.hasUUID("Worker")
                || !page.contains("Tank",Tag.TAG_LONG) || !page.contains("Anchor",Tag.TAG_LONG)
                || page.getLong("Anchor")!=quote.center().asLong() || page.getString("Estimate").isBlank()
                || NONE.equals(page.getUUID("Worker")) || !page.contains("PipesAvailable",Tag.TAG_INT)
                || !page.contains("ValvesAvailable",Tag.TAG_INT)
                || !validSupplies(page)
                || !FieldLayout.valid(quote.choice()) || quote.choice()==0) return false;
        var plan=FieldLayout.place(quote.choice(),quote.center());
        var tank=BlockPos.of(page.getLong("Tank"));
        int distance=plan.anchor().distManhattan(tank);
        return quote.equals(buildQuote(quote.menu(),plan)) && distance>plan.pipes().size() && distance<=17
                && tank.equals(plan.anchor().relative(plan.facing().getOpposite(),distance))
                && page.getInt("Missing")>0 && page.getInt("Missing")>>>distance==0
                && (assigned?Action.BUILD_ASSIGN.name().equals(page.getString("Action")) && !page.contains("Signature")
                :Action.BUILD_QUOTE.name().equals(page.getString("Action")) && page.getLong("Signature")!=0);
    }

    private static boolean validSupplies(CompoundTag page) {
        for (String key:List.of("Trips","PipesDelivery","ValvesDelivery"))
            if (!page.contains(key,Tag.TAG_INT)) return false;
        int available=page.getInt("PipesAvailable"),valves=page.getInt("ValvesAvailable");
        int pipes=Math.max(0,Integer.bitCount(page.getInt("Missing")>>>1)-available);
        int valve=Math.max(0,(page.getInt("Missing")&1)-valves);
        int trips=page.getInt("Trips");
        return available>=0 && valves>=0 && pipes==page.getInt("PipesDelivery") && valve==page.getInt("ValvesDelivery")
                && trips>=(pipes>0?1:0)+valve && trips<=pipes+valve;
    }

    public static Request buildApproval(Request quote,CompoundTag page) {
        if (!buildResult(quote,page,false)) return null;
        return new Request(quote.menu(),Action.BUILD_ASSIGN,quote.center(),quote.first(),quote.last(),
                page.getUUID("Worker"),page.getLong("Signature"),quote.choice());
    }

    public record Request(int menu,Action action,BlockPos center,BlockPos first,BlockPos last,
                          UUID id,long revision,int choice) implements CustomPacketPayload {
        static final Type<Request> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(Frontier.MOD_ID,"land_request"));
        static final StreamCodec<RegistryFriendlyByteBuf,Request> CODEC=new StreamCodec<>() {
            public Request decode(RegistryFriendlyByteBuf b) {
                return new Request(b.readVarInt(),b.readEnum(Action.class),b.readBlockPos(),b.readBlockPos(),
                        b.readBlockPos(),b.readUUID(),b.readLong(),b.readVarInt());
            }
            public void encode(RegistryFriendlyByteBuf b,Request q) {
                b.writeVarInt(q.menu); b.writeEnum(q.action); b.writeBlockPos(q.center);
                b.writeBlockPos(q.first); b.writeBlockPos(q.last); b.writeUUID(q.id);
                b.writeLong(q.revision); b.writeVarInt(q.choice);
            }
        };
        @Override public Type<Request> type(){return TYPE;}
    }
    record Page(int menu,CompoundTag data) implements CustomPacketPayload {
        static final Type<Page> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(Frontier.MOD_ID,"land_page"));
        static final StreamCodec<RegistryFriendlyByteBuf,Page> CODEC=StreamCodec.composite(
                ByteBufCodecs.VAR_INT,Page::menu,ByteBufCodecs.COMPOUND_TAG,Page::data,Page::new);
        @Override public Type<Page> type(){return TYPE;}
    }
    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent e) {
        var registrar=e.registrar("1");
        registrar.playToServer(Request.TYPE,Request.CODEC,(q,ctx)->{
            if (!(ctx.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof FactoriaCoreMenu m) || m.containerId!=q.menu
                    || !m.stillValid(player) || !m.allowMapRequest(player.serverLevel().getGameTime())) return;
            ctx.reply(new Page(q.menu,LandLedger.page(player,m.corePos(),q)));
        });
        registrar.playToClient(Page.TYPE,Page.CODEC,(reply,ctx)->{
            if (ctx.player().containerMenu instanceof FactoriaCoreMenu m && m.containerId==reply.menu)
                m.receiveLandPage(reply.data);
        });
    }
}
