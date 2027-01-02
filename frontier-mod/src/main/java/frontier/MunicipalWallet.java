package frontier;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Income remains at source. These floors detect rollback, they are never credits. */
record MunicipalWallet(long wageFloor, long surveyFloor, long surveySpent, LunchLedger lunches) {
    static final MunicipalWallet EMPTY=new MunicipalWallet(0,0,0,LunchLedger.EMPTY);

    MunicipalWallet {
        if (wageFloor<0 || surveyFloor<0 || wageFloor>Long.MAX_VALUE-surveyFloor
                || surveySpent<0 || surveySpent>surveyFloor || surveySpent>lunches.gross()
                || lunches.spent()-surveySpent>wageFloor)
            throw new IllegalArgumentException("Некорректная выписка работника");
    }

    MunicipalLunch.Wallet view(SettlementPayroll.Account wage,int surveys) {
        if (wage==null || wage.status()!=SettlementPayroll.Status.OPEN || wage.reason()!=SettlementPayroll.Reason.NONE
                || wage.paidTotal()<wageFloor || surveys<surveyFloor || wage.paidTotal()>Long.MAX_VALUE-surveys)
            throw new IllegalStateException("Сверьте договор, ведомость и оплату обходов");
        return new MunicipalLunch.Wallet(wage.paidTotal(),wage.owed(),surveys,lunches.gross()-surveySpent,surveySpent,lunches.refunds());
    }

    MunicipalWallet update(SettlementPayroll.Account wage,int surveys,LunchLedger next) {
        var proof=view(wage,surveys);
        lunches.requireTransition(next,proof.balance());
        long charge=next.gross()-lunches.gross();
        if (charge<0 || charge>proof.balance() || charge!=(next.phase()==LunchLedger.Phase.PAYING ? next.receipts().getLast().charge() : 0))
            throw new IllegalStateException("Проверьте сумму покупки");
        // Spend the unspent part of earned fees first. Future surveys cannot refinance an old meal.
        return new MunicipalWallet(proof.wages(),surveys,surveySpent+Math.min(charge,surveys-surveySpent),next);
    }

    CompoundTag write(UUID worker) {
        var row=new CompoundTag();
        row.putUUID("Npc",worker);
        row.putLong("WageFloor",wageFloor);
        row.putLong("SurveyFloor",surveyFloor);
        row.putLong("SurveySpent",surveySpent);
        row.put("Lunches",lunches.write());
        return row;
    }

    static MunicipalWallet read(CompoundTag row) {
        var out=new MunicipalWallet(SettlementData.number(row,"WageFloor"),SettlementData.number(row,"SurveyFloor"),
                SettlementData.number(row,"SurveySpent"),LunchLedger.read(row.getCompound("Lunches")));
        if (!out.write(row.getUUID("Npc")).equals(row)) throw new IllegalArgumentException("invalid municipal wallet");
        return out;
    }
}
