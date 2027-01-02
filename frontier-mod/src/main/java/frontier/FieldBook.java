package frontier;

import frontier.SettlementService.Context;
import frontier.Territory.Parcel;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static frontier.Territory.require;

/** The map provides a field cell, never a farmer ID. The same farmer can own several registered fields. */
final class FieldBook {
    private FieldBook() {}

    private static boolean owned(Context c,Parcel field) {
        return field!=null && field.kind()==Territory.Kind.FIELD && field.state()==Territory.State.ACTIVE
                && field.town().equals(c.town().id()) && field.owner().equals(c.actor().getUUID());
    }

    private static String review(Context c,Parcel field,BlockPos pos,CompoundTag card,boolean inspect) {
        var level=c.level();
        if (!level.hasChunkAt(pos) || !level.mayInteract(c.actor(),pos)
                || !CourierAccess.permitted(level,c.actor(),new BlockPos[]{pos}))
            return "Проверьте доступ к полю и загрузку участка";
        var farmer=c.town().independent(field.operator());
        if (farmer==null || !field.operator().equals(farmer.lotOwner()))
            return "У поля нет действующего фермера";
        var sites=new ArrayList<LandReview.Site>(1);
        Earthworks.visitSites(level,s->{
            var p=s.plot();
            if (s.farmer().equals(farmer.npc()) && p.owner().equals(field.owner()) && p.town().equals(field.town())
                    && p.core().equals(c.core().getBlockPos()) && Territory.columns(s.beds()).contains(pos)) sites.add(s);
        });
        if (sites.size()!=1) return "Для этого поля нет поручения по уходу";
        var site=sites.getFirst();
        if (!field.cells().containsAll(Territory.columns(site.beds())))
            return "Поручение фермера относится к другому полю";
        card.putInt("Beds",site.beds().size());
        card.putUUID("CareOrder",site.order());
        card.putBoolean("Dry",site.outlet()==null);
        card.putInt("Layout",site.layout());
        if (inspect && site.layout()>=33) {
            card.putLong("DrillStart",FieldLayout.restore(site.layout(),site.beds()).drillStart().asLong());
        }
        var access=inspect?FieldAccess.check(level,site.plot(),c.actor()):null;
        if (access!=null) {
            var groups=new ArrayList<java.util.List<BlockPos>>();
            Earthworks.visitSites(level,s->{if (s.farmer().equals(site.farmer())) groups.add(s.beds());});
            Earthworks.visitSites(level,s->{
                if (s.farmer().equals(site.farmer()) && FieldLayout.grain(s.layout())
                        && s.beds().stream().allMatch(p->level.hasChunkAt(p) && level.isEmptyBlock(p.above())))
                    card.putBoolean("GrainField",true);
            });
            card.putString("Load",FieldCapacity.quote(access.chest(),groups,java.util.List.of()).summary());
        }
        var ledger=FieldLedger.get(level);
        var job=ledger.quarantined()?null:ledger.jobs.get(site.farmer());
        if (job!=null && job.plot.owner().equals(field.owner()) && job.plot.town().equals(field.town())
                && job.plot.core().equals(site.plot().core()) && job.plot.work().equals(site.plot().work())) {
            card.putBoolean("Surplus",job.plan.surplus);
            card.putBoolean("PreferGrain",job.plan.preferGrain);
            var bed=job.plan.beds.stream().filter(b->b.plot.soil().getX()==pos.getX()
                    && b.plot.soil().getZ()==pos.getZ() && site.beds().contains(b.plot.soil())).findFirst().orElse(null);
            if (bed!=null) {
                if (bed.harvestDue>0) {
                    card.putUUID("HarvestOrder",bed.plot.order());
                    card.putLong("HarvestSoil",bed.plot.soil().asLong());
                    card.putLong("HarvestDue",bed.harvestDue);
                    card.putInt("Harvests",bed.harvests);
                    card.putString("Finish",bed.finish);
                    card.putBoolean("CanStop",bed.canStop());
                }
                if (inspect) {
                    card.putString("Forecast",bed.forecast);
                    card.putString("Planting",planting(bed)
                            +(job.plan.surplus?" · продажа излишков моркови и капусты":"")
                            +(FieldLayout.grain(site.layout())?(job.plan.preferGrain?" · сначала злаки":" · свободный выбор"):""));
                }
            }
        }
        if (!inspect) return "";
        var outlet=site.outlet();
        if (outlet==null) return "В поручении не отмечена точка подачи воды";
        var npc=level.getEntity(farmer.npc());
        if (npc==null || !npc.isAlive() || npc.isRemoved()) return "Фермер недоступен. Проверьте загрузку его участка";
        if (!level.hasChunkAt(outlet) || !level.mayInteract(c.actor(),outlet)
                || !CourierAccess.permitted(level,c.actor(),new BlockPos[]{outlet}))
            return "Проверьте доступ к точке подачи воды";
        card.putLong("Outlet",outlet.asLong());
        // Read the existing instruction only. No forecast, consent, stop timer or pump action on inspection.
        var inlet=Territory.get(level).at(outlet);
        if (inlet!=null && inlet.kind()==Territory.Kind.WATER && inlet.state()==Territory.State.ACTIVE
                && inlet.town().equals(field.town()) && inlet.owner().equals(field.owner())) {
            var status=level.getBlockEntity(outlet) instanceof IrrigationValve valve && !valve.isRemoved()
                    ?valve.status(c.actor(),site.order()):"Автополив недоступен · на водозаборе нет вентиля";
            card.putString("Irrigation",status);
        }
        return "";
    }

    /** Multiple beds can share the same order. Pin the soil, field revision and care instruction as well. */
    record HarvestOffer(Parcel field,UUID care,UUID order,BlockPos soil,long nonce,long expires) {
        boolean matches(LandBook.Request q,long now,Parcel current,CompoundTag card) {
            return q.action()==LandBook.Action.HARVEST_STOP && q.choice()==0 && nonce!=0 && now<expires && q.revision()==nonce
                    && order.equals(q.id()) && soil.equals(q.first()) && soil.equals(q.last()) && field.equals(current)
                    && card.getBoolean("CanStop") && card.hasUUID("CareOrder") && care.equals(card.getUUID("CareOrder"))
                    && card.hasUUID("HarvestOrder") && card.contains("HarvestSoil")
                    && order.equals(card.getUUID("HarvestOrder")) && soil.asLong()==card.getLong("HarvestSoil")
                    && card.getLong("HarvestDue")>0;
        }
    }

    static void offer(Context c,Parcel field,LandBook.Request q,CompoundTag out) {
        var card=out.getCompound("FieldCare");
        if (!card.getBoolean("CanStop") || !(c.actor().containerMenu instanceof FactoriaCoreMenu menu)
                || menu.containerId!=q.menu() || !menu.corePos().equals(c.core().getBlockPos()) || !menu.stillValid(c.actor())) return;
        long nonce=UUID.randomUUID().getLeastSignificantBits();
        menu.harvestOffer=new HarvestOffer(field,card.getUUID("CareOrder"),card.getUUID("HarvestOrder"),
                BlockPos.of(card.getLong("HarvestSoil")),nonce,c.level().getGameTime()+1200);
        card.putLong("HarvestSignature",nonce);
    }

    static void stop(Context c,LandBook.Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu,"Откройте книгу фактории");
        var menu=(FactoriaCoreMenu)c.actor().containerMenu;
        var offer=menu.harvestOffer;
        menu.harvestOffer=null;
        String changed="Сбор или грядка изменились. Снова осмотрите поле";
        require(offer!=null && menu.containerId==q.menu() && menu.corePos().equals(c.core().getBlockPos())
                && menu.stillValid(c.actor()) && SettlementService.hiringOpen(c.core()),changed);
        var field=Territory.get(c.level()).at(offer.soil());
        require(owned(c,field) && offer.field().equals(field),changed);
        var card=new CompoundTag();
        // A missing water outlet does not prevent stopping a harvest, including on dry fields.
        String denied=review(c,field,offer.soil(),card,false);
        require(denied.isEmpty(),denied);
        require(offer.matches(q,c.level().getGameTime(),field,card),changed);
        require(FieldWork.stopHarvest(c.actor(),menu.corePos(),field.operator(),offer.order(),offer.soil()),
                "Проверьте поручение, доступ фермера и рабочий сундук");
        out.putUUID("Order",offer.order());
        out.putLong("Pos",offer.soil().asLong());
    }

    static String planting(FieldLedger.Job bed) {
        String crop=bed.crop==null?"":" · "+bed.crop.label;
        String note=switch (bed.status) {
            case "CAPACITY" -> "верните подходящую мотыгу в рабочий сундук";
            case "ACCESS" -> "проверьте доступ и рабочий сундук";
            case "UNAVAILABLE","UNLOADED" -> "проверьте загрузку фермы и присутствие владельца";
            case "UNREACHABLE" -> "нет прохода";
            case "NO_SPACE" -> "освободите место в сундуке";
            case "NO_SEED" -> "нужны семена моркови, капусты, ячменя, томата или тыквы";
            case "NO_SUPPORT" -> "для томата положите обычную палку в рабочий сундук, начиная с ячейки 3";
            case "NO_HEADROOM" -> bed.phase==FieldLedger.Phase.HARVEST
                    ?"проверьте целостность верхушки томата и доступ к ней"
                    :"для томата нужен свободный и доступный второй блок над пашней";
            case "NO_FRUIT_SPACE" -> "для тыквы оставьте сбоку свободную почву. Проверьте все стороны, соседние грядки и границы поселения";
            case "WAIT_FRUIT" -> "ждёт плод тыквы рядом с растением";
            case "FORECAST" -> "расчёт погоды и срока созревания пока недоступен";
            case "WEATHER" -> "ждёт подходящей погоды на весь срок созревания";
            case "CLIMATE" -> "культура не подходит для текущей погоды и влажности";
            case "HYDRATION" -> "проверьте влажность и подачу воды";
            case "SOIL","OCCUPIED" -> "проверьте пашню и место над ней";
            case "CROP_MISSING","DROP_CHANGED","HELD" -> "нужна сверка растения и урожая";
            case "DROPS_DISABLED","CANCELLED" -> "действие в мире запрещено или отменено";
            default -> switch (bed.phase) {
                case SCOUT -> "осмотр грядки";
                case FETCH -> "идёт за семенами";
                case PLANT -> "посев";
                case GROW -> "растёт";
                case HARVEST -> "уборка";
                case PICKUP -> "подбор урожая";
                case RESTOCK,RETURN -> "возвращается к сундуку";
                case DONE -> "урожай сдан";
                case SKIPPED -> "пропущена";
                case HELD -> "нужна сверка";
            };
        };
        String forecast=bed.forecast.isBlank()?"":"\n"+bed.forecast;
        if (bed.harvestDue>0) {
            String state=switch (bed.finish) {
                case "STOPPED" -> "сбор остановлен владельцем";
                case "WEATHER" -> "для следующего урожая не хватит подходящей погоды";
                case "DEAD" -> "растение погибло";
                case "LOST" -> "растение утрачено";
                default -> "повторный сбор по погоде";
            };
            return "Грядка"+crop+" · доставок "+bed.harvests+" · "+state
                    +(bed.phase==FieldLedger.Phase.DONE?"":" · "+note)+forecast;
        }
        return "Грядка · цикл "+bed.cycle+" из "+bed.plan.cycles+crop+" · "+note+forecast;
    }

    static void inspect(Context c,Parcel field,BlockPos pos,CompoundTag out) {
        if (!owned(c,field)) return;
        var card=new CompoundTag();
        card.putLong("Pos",pos.asLong());
        card.putInt("Beds",0);
        try {
            card.putString("Reason",review(c,field,pos,card,true));
        } catch (IllegalArgumentException|IllegalStateException unavailable) {
            // An unavailable maintenance ledger must not prevent ordinary land inspection.
            card.putString("Reason","Сначала сверьте поручение по уходу за полем");
        }
        out.put("FieldCare",card);
    }

    static void forecast(Context c,LandBook.Request q,CompoundTag out) {
        require(c.actor().containerMenu instanceof FactoriaCoreMenu menu && menu.containerId==q.menu()
                && menu.corePos().equals(c.core().getBlockPos()) && menu.stillValid(c.actor())
                && SettlementService.hiringOpen(c.core()),"Откройте книгу действующей фактории");
        require(q.first().equals(q.last()) && q.choice()>=0 && q.choice()<FieldCrop.values().length,"Выберите одну точку и культуру");
        var field=Territory.get(c.level()).at(q.first());
        require(owned(c,field) && field.id().equals(q.id()) && field.version()==q.revision(),
                "Участок изменился. Снова осмотрите своё действующее поле");
        inspect(c,field,q.first(),out);
        String reason=out.getCompound("FieldCare").getString("Reason");
        require(reason.isEmpty(),reason);
        var crop=FieldCrop.values()[q.choice()];
        String forecast=Earthworks.forecast(c.actor(),c.core().getBlockPos(),field.operator(),crop,q.first());
        out.putUUID("Parcel",field.id());
        out.putLong("Version",field.version());
        out.putLong("Pos",q.first().asLong());
        out.putInt("Choice",q.choice());
        String work=out.getCompound("FieldCare").getString("Planting");
        out.putString("Forecast",work.isEmpty()?forecast:forecast+"\n"+work);
    }
}
