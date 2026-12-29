package frontier;

import frontier.LandBook.Request;
import frontier.SettlementService.Context;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;

import static frontier.LandBook.*;
import static frontier.Territory.require;

/** One signed-in owner's view of a layer. Selection is never a grant of rights. */
final class LandLedger {
    private LandLedger() {}
    static CompoundTag page(ServerPlayer player,BlockPos core,Request q) {
        var out=new CompoundTag();
        out.putString("Action",q.action().name());
        if (q.action()!=Action.UPGRADE) YardLand.discard(player);
        try {
            var c=LandFoundation.context(player,core);
            require(player.getUUID().equals(c.town().owner()) && player.mayBuild() && player.isAlive(),"Нужен владелец поселения");
            boolean milk=q.action()==Action.MILK_LIST || q.action()==Action.MILK_QUOTE
                    || q.action()==Action.MILK_ASSIGN || q.action()==Action.MILK_CANCEL;
            boolean cheese=q.action()==Action.CHEESE_LIST || q.action()==Action.CHEESE_QUOTE || q.action()==Action.CHEESE_ASSIGN;
            boolean tax=q.action()==Action.FARM_TAX_VIEW || q.action()==Action.FARM_TAX_SET;
            boolean purchase=q.action()==Action.FARM_TARGET_VIEW || q.action()==Action.FARM_TARGET_SET
                    || q.action()==Action.FARM_LIST || q.action()==Action.FARM_QUOTE
                    || q.action()==Action.FARM_BUY || q.action()==Action.FARM_CANCEL;
            boolean build=q.action()==Action.BUILD_QUOTE || q.action()==Action.BUILD_ASSIGN || q.action()==Action.BUILD_RETURN;
            boolean drill=q.action()==Action.DRILL_QUOTE || q.action()==Action.DRILL_ASSIGN;
            boolean planting=q.action()==Action.HARVEST_STOP || q.action()==Action.PLANT_QUOTE || q.action()==Action.PLANT_ASSIGN;
            boolean care=q.action()==Action.CARE_LIST || q.action()==Action.CARE_QUOTE || q.action()==Action.CARE_ASSIGN || q.action()==Action.CARE_STOP;
            boolean pen=q.action()==Action.PEN_QUOTE || q.action()==Action.PEN_ASSIGN || q.action()==Action.PEN_STOP;
            boolean dairy=q.action()==Action.DAIRY_LIST || q.action()==Action.DAIRY_QUOTE || q.action()==Action.DAIRY_ASSIGN;
            boolean keeper=q.action()==Action.KEEPER_LIST || q.action()==Action.KEEPER_OPEN || q.action()==Action.KEEPER_HIRE
                    || q.action()==Action.DAIRY_STAFF || q.action()==Action.DAIRY_OPEN || q.action()==Action.DAIRY_HIRE;
            boolean irrigation=q.action()==Action.SET_IRRIGATION || q.action()==Action.CLEAR_IRRIGATION;
            boolean network=irrigation || q.action()==Action.CONNECT_NETWORK || q.action()==Action.DISCONNECT_NETWORK;
            if (player.containerMenu instanceof FactoriaCoreMenu menu) {
                if (q.action()!=Action.MILK_ASSIGN) menu.milkOffer=null;
                if (q.action()!=Action.CHEESE_ASSIGN) {
                    menu.cheeseOffer=null;
                    menu.wheelOffer=null;
                    menu.cellarOffer=null;
                    menu.serviceOffer=null;
                    menu.lossOffer=null;
                }
                if (q.action()!=Action.FARM_TAX_SET) menu.taxOffer=null;
                if (q.action()!=Action.FARM_TARGET_SET) menu.targetOffer=null;
                if (q.action()!=Action.FARM_BUY) menu.purchaseOffer=null;
                if (purchase) menu.kitchenOffer=null;
                if (q.action()!=Action.BUILD_ASSIGN) menu.buildOffer=null;
                if (q.action()!=Action.DRILL_ASSIGN) menu.drillOffer=null;
                if (q.action()!=Action.HARVEST_STOP) menu.harvestOffer=null;
                if (q.action()!=Action.PLANT_ASSIGN) menu.plantingOffer=null;
                if (q.action()!=Action.CARE_ASSIGN) menu.careOffer=null;
                if (q.action()!=Action.PEN_ASSIGN) menu.penOffer=null;
                if (q.action()!=Action.PEN_STOP) menu.penStops.clear();
                if (q.action()!=Action.DAIRY_ASSIGN) menu.dairyOffer=null;
                if (!keeper) menu.keeperOffer=null;
                if (!network) menu.networkOffer=null;
                if (milk || pen || cheese || tax || purchase || dairy || keeper || network || care || planting || drill || build) {
                    menu.deliveryOffer=null;
                    menu.supplyOffer=null;
                }
            }
            if (milk || pen || cheese || tax || purchase || dairy || keeper || network || care || planting || drill || build) {
                if (milk) MilkRunBook.page(c,q,out);
                else if (pen) DairyPenBook.page(c,q,out);
                else if (cheese) CheeseBook.page(c,q,out);
                else if (tax) FarmTax.page(c,q,out);
                else if (purchase) KitchenOrderBook.page(c,q,out);
                else if (build) IrrigationBook.page(c,q,out);
                else if (drill) FieldDrillBook.page(c,q,out);
                else if (q.action()==Action.HARVEST_STOP) FieldBook.stop(c,q,out);
                else if (planting) FieldPlantingBook.page(c,q,out);
                else if (care) FieldCareBook.page(c,q,out);
                else if (dairy) DairyBook.page(c,q,out);
                else if (keeper) KeeperBook.page(c,q,out);
                else if (irrigation) StorageNetworks.applyIrrigation(c,q,out);
                else StorageNetworks.apply(c,q,out);
                out.putBoolean("Success",true);
                return out;
            }
            if (q.action()==Action.DELIVERY_LIST || q.action()==Action.DELIVERY_SEND || q.action()==Action.DELIVERY_CANCEL) {
                DeliveryBook.page(c,q,out);
                out.putBoolean("Success",true);
                return out;
            }
            if (player.containerMenu instanceof FactoriaCoreMenu menu) menu.deliveryOffer=null;
            if (q.action()==Action.FIELD_FORECAST) {
                FieldBook.forecast(c,q,out);
                out.putBoolean("Success",true);
                return out;
            }
            if (q.action()==Action.KITCHENS || q.action()==Action.REMOVE_COUNTER || q.action()==Action.MARK_COUNTER
                    || q.action()==Action.PANTRY_VISIT) {
                KitchenBook.page(c,q,out);
                out.putBoolean("Success",true);
                return out;
            }
            require(c.level().isInWorldBounds(q.center()) && c.level().isInWorldBounds(q.first())
                    && c.level().isInWorldBounds(q.last()),"Координаты вне мира");
            var land=Territory.get(c.level());
            var survey=LandSurvey.get(c.level());
            boolean working=SettlementService.hiringOpen(c.core());
            require(working || q.action()==Action.READ || q.action()==Action.PREVIEW || q.action()==Action.FOUND,
                    "Для работ достройте пост и разметьте рынок");
            var message=apply(c,core,q,out);
            if (q.action()==Action.FOUND) c=LandFoundation.context(player,core);
            var town=c.town().id();
            out.putBoolean("Working",working);
            if (working && q.action()==Action.READ) {
                out.putString("BuildStatus",IrrigationBuild.status(c));
                var delivery=IrrigationBuild.delivery(c);
                if (delivery!=null) {
                    try {
                        var v=CourierJob.status(player,delivery);
                        if (v.phase()==CourierJob.Phase.RESERVED || v.phase()==CourierJob.Phase.CARRYING) {
                            out.putUUID("BuildDelivery",delivery);
                            out.putLong("BuildAnchor",IrrigationBuild.deliveryAnchor(c).asLong());
                            out.putInt("BuildPhase",v.phase().ordinal());
                        }
                    } catch (IllegalArgumentException|IllegalStateException unavailable) {
                        out.putString("BuildStatus","Для монтажа нужна сверка доставки");
                    }
                }
            }
            out.putBoolean("Success",true);
            out.putString("Message",message);
            out.putInt("Area",land.area(town));
            out.putInt("Limit",working && land.bounded(town)?YardGrowth.limit(c):Territory.FIRST_LIMIT);
            out.putInt("Reserved",working && land.bounded(town)?LandDevelopment.reserved(c):0);
            out.putLong("Center",q.center().asLong());
            var z=c.core().marketZone();
            out.putLong("ProposedA",new BlockPos(Math.min(core.getX()-9,z==null?core.getX():z.minX()),core.getY()-1,
                    Math.min(core.getZ()-9,z==null?core.getZ():z.minZ())).asLong());
            out.putLong("ProposedB",new BlockPos(Math.max(core.getX()+9,z==null?core.getX():z.maxX()),core.getY()-1,
                    Math.max(core.getZ()+9,z==null?core.getZ():z.maxZ())).asLong());
            var post=LandFoundation.layout(c.core());
            out.putLong("Shop",post.anchor().asLong());
            out.putLong("ShopEnd",post.at(6,0,6).asLong());
            out.putLong("YardEnd",post.at(14,0,14).asLong());
            // An inspection picks a real trace, even if the player clicked the added part of a building.
            // A later READ uses this point only to revalidate the selection while panning or changing Y.
            LandSurvey.Finding focus=null;
            if (working && (q.action()==Action.INSPECT && out.hasUUID("Finding")
                    || q.action()==Action.READ && !NONE.equals(q.id()))) {
                var f=survey.at(q.first());
                if (f!=null && f.town().equals(town) && (q.action()==Action.INSPECT
                        || f.id().equals(q.id()) && f.version()==q.revision() && f.traces().contains(q.first()))) {
                    focus=f;
                    var anchor=f.traces().contains(q.first()) ? q.first() : f.traces().stream().min(
                            java.util.Comparator.comparingInt((BlockPos p)->p.distManhattan(q.first()))
                                    .thenComparingLong(BlockPos::asLong)).orElseThrow();
                    out.putLong("Anchor",anchor.asLong());
                    out.putUUID("Focus",f.id());
                    out.putLong("FocusVersion",f.version());
                }
            }
            var cells=new byte[SIDE*SIDE];
            var outline=focus==null?null:new byte[cells.length];
            for (int i=0;i<cells.length;i++) {
                var p=q.center().offset(i%SIDE-R,0,i/SIDE-R);
                boolean owned=land.inside(town,p);
                int color=owned ? 1 : 0;
                if (owned) {
                    var parcel=land.at(p);
                    var finding=survey.at(p);
                    if (focus!=null && finding==focus)
                        outline[i]=(byte)(focus.traces().contains(p)?2:1);
                    if (parcel!=null) color=switch (parcel.state()) {
                        case RESERVED -> 3;
                        case CLEARING -> 4;
                        case ACTIVE -> 10+parcel.kind().ordinal();
                    };
                    else if (finding!=null) color=finding.reviewed()?6:5;
                    else if (c.roster().claimed(p.asLong())) color=7;
                }
                if (z!=null && p.getX()>=z.minX() && p.getX()<=z.maxX() && p.getZ()>=z.minZ() && p.getZ()<=z.maxZ()
                        && color<=1) color=8;
                if (p.getX()==core.getX() && p.getZ()==core.getZ()) color=2;
                cells[i]=(byte)color;
            }
            out.putByteArray("Cells",cells);
            if (outline!=null) out.putByteArray("Outline",outline);
            var people=new ListTag();
            if (working) for (var r:c.town().residents()) {
                var v=c.town().vacancy(r.vacancy());
                if (v!=null && r.phase()==SettlementRoster.Phase.HIRED && v.role().equals("artisan")) {
                    var person=new CompoundTag();
                    person.putUUID("Id",r.npc());
                    person.putLong("Work",v.work());
                    person.putInt("Earned",LandDevelopment.earnings(c,r.npc()));
                    people.add(person);
                }
            }
            out.put("Staff",people);
            for (var job:Territory.get(c.level()).outstanding()) if (job.town.equals(town)) {
                out.putUUID("Project",job.id);
                out.putString("Phase",job.phase.name());
                out.putString("Status",job.status);
                out.putInt("Visited",job.visited);out.putInt("Held",job.held());
                out.putInt("Bonus",job.paid());out.putBoolean("PerCorner",job.perCorner());
                out.putLong("Low",job.low.asLong());out.putLong("High",job.high.asLong());
            }
        } catch (IllegalArgumentException|IllegalStateException ex) {
            YardLand.discard(player);
            if (player.containerMenu instanceof FactoriaCoreMenu menu) {
                menu.networkOffer=null;
                menu.careOffer=null;
                menu.harvestOffer=null;
                menu.plantingOffer=null;
                menu.drillOffer=null;
                menu.buildOffer=null;
                menu.purchaseOffer=null;
                menu.taxOffer=null;
                menu.targetOffer=null;
                menu.penOffer=null;
                menu.penStops.clear();
                menu.cheeseOffer=null;
                menu.wheelOffer=null;
                menu.cellarOffer=null;
                menu.serviceOffer=null;
                menu.lossOffer=null;
                menu.dairyOffer=null;
                menu.keeperOffer=null;
            }
            out.remove("GalleryToken");out.remove("Gallery");out.putBoolean("Success",false);
            var reason=String.valueOf(ex.getMessage());
            out.putString("Error",reason.substring(0,Math.min(reason.length(),384)));
        }
        return out;
    }

    // Never use arbitrary map coordinates to prospect for hidden containers. Only an
    // actual surveyed trace or a cell already assigned to this owner can show a card.
    private static void device(Context c,BlockPos pos,LandSurvey.Finding f,Territory.Parcel p,CompoundTag out) {
        var town=c.town().id();
        if (p!=null) {
            if (!town.equals(p.town()) || !c.actor().getUUID().equals(p.owner())
                    || p.state()!=Territory.State.ACTIVE) return;
        } else if (f==null || !town.equals(f.town()) || f.use()==LandSurvey.Use.PRIVATE
                || !f.traces().contains(pos)) return;
        StorageSurvey.at(c.level(),pos).ifPresent(d->{
            if (!c.level().mayInteract(c.actor(),pos)
                    || !CourierAccess.permitted(c.level(),c.actor(),new BlockPos[]{pos})) return;
            var card=new CompoundTag();
            card.putLong("Pos",pos.asLong());
            card.putString("Id",d.id().toString());
            card.putString("Name",d.name());
            card.putString("Kind",d.kind());
            card.putString("Resource",d.resource());
            card.putString("Cooling",d.cooling());
            card.putString("Stage",d.stage());
            card.putString("Hint",d.hint());
            StorageNetworks.review(c,pos,card);
            out.put("Device",card);
        });
    }

    private static String apply(Context c,BlockPos core,Request q,CompoundTag out) {
        var player=c.actor(); var a=q.first(); var b=q.last(); var id=q.id();
        var land=Territory.get(c.level());
        return switch (q.action()) {
            case MILK_LIST,MILK_QUOTE,MILK_ASSIGN,MILK_CANCEL,PEN_QUOTE,PEN_ASSIGN,PEN_STOP,CHEESE_LIST,CHEESE_QUOTE,CHEESE_ASSIGN,KITCHENS,REMOVE_COUNTER,MARK_COUNTER,PANTRY_VISIT,DELIVERY_LIST,DELIVERY_SEND,DELIVERY_CANCEL,
                    DAIRY_LIST,DAIRY_QUOTE,DAIRY_ASSIGN,DAIRY_STAFF,DAIRY_OPEN,DAIRY_HIRE,
                    KEEPER_LIST,KEEPER_OPEN,KEEPER_HIRE,CONNECT_NETWORK,DISCONNECT_NETWORK,FIELD_FORECAST,
                    SET_IRRIGATION,CLEAR_IRRIGATION,CARE_LIST,CARE_QUOTE,CARE_ASSIGN,CARE_STOP,PLANT_QUOTE,PLANT_ASSIGN,HARVEST_STOP,
                    DRILL_QUOTE,DRILL_ASSIGN,BUILD_QUOTE,BUILD_ASSIGN,BUILD_RETURN,FARM_LIST,FARM_QUOTE,FARM_BUY,FARM_CANCEL,FARM_TAX_VIEW,FARM_TAX_SET,FARM_TARGET_VIEW,FARM_TARGET_SET ->
                    throw new IllegalStateException("Откройте соответствующий раздел книги");
            case ADVANCE_REVIEW,ADVANCE -> AdvanceBook.page(c,q,out);
            case CONNECT_BIN,DISCONNECT_BIN -> WarehouseSupply.apply(c,q,out);
            case READ -> "";
            case INSPECT -> {
                require(land.inside(c.town().id(),a),"Точка за границей");
                var f=LandSurvey.get(c.level()).at(a);
                var p=land.at(a);
                if (f==null) KeeperBook.inspect(c,a,out);
                device(c,a,f,p,out);
                StorageNetworks.withdrawal(c,a,out);
                // A legacy field may already be registered while its water point still needs review.
                if (p==null || p.kind()==Territory.Kind.FIELD && p.state()==Territory.State.ACTIVE
                        && p.town().equals(c.town().id()) && p.owner().equals(player.getUUID()))
                    for (var old:LandReview.pending(player,core)) if ((p==null || p.operator().equals(old.farmer()))
                            && (old.beds().contains(a) || old.beds().contains(a.below()) || old.beds().contains(a.above()))) {
                        out.putUUID("OldOrder",old.order()); out.putUUID("Farmer",old.farmer());
                        out.putInt("Beds",old.beds().size());
                        break;
                    }
                if (f!=null && f.town().equals(c.town().id())) {
                    out.putUUID("Finding",f.id());out.putLong("Version",f.version());
                    out.putInt("Use",f.use().ordinal());
                    out.putLong("First",f.low().asLong());out.putLong("Last",f.high().asLong());
                    if (!out.hasUUID("OldOrder")) yield f.reviewed()?"Контур уже уточнён":"Проверьте границы и назначение";
                }
                if (out.hasUUID("OldOrder")) yield "Прежнее поле · "+out.getInt("Beds")+" грядок";
                if (p!=null && p.town().equals(c.town().id())) {
                    out.putUUID("Parcel",p.id());out.putLong("Version",p.version());
                    if (p.order()!=null) out.putUUID("Decree",p.order());
                    var certificate=land.certificate(p.id());
                    if (certificate!=null && p.owner().equals(player.getUUID())) {
                        var bins=certificate.bins();
                        out.putUUID("Inspector",certificate.inspector());
                        out.putLongArray("Bins",bins.stream().mapToLong(BlockPos::asLong).toArray());
                        WarehouseSupply.review(c,p,certificate,out);
                        yield "Навес принят · сундуки "+bins.getFirst().toShortString()+" и "+bins.getLast().toShortString();
                    }
                    out.putBoolean("Field",p.kind()==Territory.Kind.FIELD);
                    FieldBook.inspect(c,p,a,out);
                    FieldBook.offer(c,p,q,out);
                    if (out.contains("FieldCare")) {
                        var care=out.getCompound("FieldCare");
                        var reason=care.getString("Reason");
                        if (!reason.isEmpty()) yield reason;
                        yield care.contains("Irrigation")?care.getString("Irrigation"):"Поле · доступен прогноз полива";
                    }
                    yield p.kind().label+" · "+p.cells().size()+" · "+p.owner().toString().substring(0,8);
                }
                yield c.roster().claimed(a.asLong())?"Рабочая точка поселения":"Участок не зарегистрирован";
            }
            case FOUND -> LandCommand.found(player,core,a,b);
            case YARD,UPGRADE -> YardGrowth.page(c,q,out);
            case PLAN,BOOK,WITHDRAW -> LandPlans.warehouse(player,core,q,out);
            case PERMIT_CANOPY,ACCEPT_CANOPY -> WarehouseAgreement.act(c,core,q);
            case PREVIEW -> {
                out.putLong("CornerA",a.asLong());out.putLong("CornerB",b.asLong());
                yield LandCommand.firstBoundary(player,core,a,b,false);
            }
            case SCAN -> "Новых объектов · "+LandSurvey.scan(c,a,b,false).size();
            case REVISE -> {
                var uses=LandSurvey.Use.values();
                require(q.choice()>=0 && q.choice()<uses.length,"Неизвестное назначение");
                LandSurvey.revise(c,id,q.revision(),a,b,uses[q.choice()]);
                yield "Контур сохранён. Права не изменены";
            }
            case ROAD -> { LandReview.road(player,core,a,b); yield "Общий проход защищён"; }
            case STORE -> { LandReview.warehouse(player,core,a); yield "Склад сверен"; }
            case RECONCILE -> {
                var old=LandReview.pending(player,core).stream().filter(s->s.order().equals(id)).findFirst()
                        .orElseThrow(()->new IllegalArgumentException("Поручение изменилось"));
                LandReview.reconcile(player,core,old.farmer(),id);
                yield "Поле сверено";
            }
            case DEMOLISH,CANCEL,FINISH -> {
                var p=land.at(a);
                require(p!=null && p.id().equals(id) && p.version()==q.revision()
                        && p.town().equals(c.town().id()),"Перечитайте карточку поля");
                if (q.action()==Action.DEMOLISH) {
                    LandCommand.demolish(player,core,id);
                    yield "Указ подписан. Расчистите поле вручную";
                }
                require(p.order()!=null,"Нет действующего указа");
                if (q.action()==Action.CANCEL) {
                    LandCommand.cancel(player,core,p.order());yield "Указ отменён";
                }
                LandCommand.finish(player,core,p.order());yield "Поле освобождено";
            }
            case WALLET -> {
                require(c.town().resident(id)!=null,"Выберите сотрудника этого поселения");
                var w=MunicipalLunch.wallet(player,id);
                out.putUUID("Account",id);
                out.putLong("Wages",w.wages());
                out.putLong("Bonus",w.surveys());
                out.putLong("Spent",w.wageSpent()+w.surveySpent());
                out.putLong("Owed",w.owed());
                out.putLong("Balance",w.balance());
                out.putInt("Price",RestaurantCounter.PRICE);
                yield "";
            }
            case QUOTE,START -> {
                var r=c.town().resident(id);
                require(r!=null && c.town().vacancy(r.vacancy())!=null,"Выберите землемера");
                int y=BlockPos.of(c.town().vacancy(r.vacancy()).work()).getY();
                var low=new BlockPos(Math.min(a.getX(),b.getX()),y-1,Math.min(a.getZ(),b.getZ()));
                var high=new BlockPos(Math.max(a.getX(),b.getX()),y+2,Math.max(a.getZ(),b.getZ()));
                var v=LandDevelopment.preview(c,id,low,high);
                if (q.action()==Action.QUOTE) {
                    out.putInt("Budget",v.budget());out.putInt("Added",v.area());
                    yield v.status();
                }
                require(v.budget()==q.choice() && v.area()==q.revision(),"Смета изменилась");
                LandDevelopment.start(c,UUID.randomUUID(),id,low,high);
                yield "Выезд заказан";
            }
            case PAUSE,RESUME,APPROVE,ABORT -> {
                var j=land.survey(id);
                require(j!=null && j.town.equals(c.town().id()),"Проект недоступен");
                var v=switch (q.action()) {
                    case PAUSE -> LandDevelopment.pause(c,id);
                    case RESUME -> LandDevelopment.resume(c,id);
                    case APPROVE -> LandDevelopment.approve(c,id);
                    default -> LandDevelopment.cancel(c,id);
                };
                yield v.status();
            }
        };
    }
}
