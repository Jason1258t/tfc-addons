package frontier;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/** Occupancy and profession are independent of who, if anyone, pays for work. */
public final class SettlementResidency {
    private SettlementResidency() {}

    public enum Form { MUNICIPAL, PRIVATE, INDEPENDENT }
    public enum Stage { APPROVED, ARRIVING, SETTLED }

    /** C2 uses the fresh employee UUID as contract ID. Municipal payments follow the town's current treasury. */
    public record Contract(UUID id, UUID employer, @Nullable Long privateChest) {
        public Contract {
            Objects.requireNonNull(id);
            Objects.requireNonNull(employer);
        }
    }

    public record Person(UUID npc, long bed, long work, String workBlock, long since,
                         String profession, Form form, Stage stage, @Nullable Contract contract) {
        public Person {
            Objects.requireNonNull(npc);
            Objects.requireNonNull(stage);
            Objects.requireNonNull(form);
            if (since < 0 || bed == work || workBlock.isBlank() || ResourceLocation.tryParse(workBlock) == null)
                throw new IllegalArgumentException("invalid residence");
            if (!profession.equals("farmer") && !SettlementRoles.get().contains(profession))
                throw new IllegalArgumentException("unknown profession");
            if (form == Form.INDEPENDENT) {
                if (contract != null || !profession.equals("farmer") || !"minecraft:chest".equals(workBlock))
                    throw new IllegalArgumentException("invalid independent farm");
            } else if (stage != Stage.SETTLED || contract == null || !npc.equals(contract.id)
                    || (form == Form.PRIVATE) != (contract.privateChest != null)) {
                throw new IllegalArgumentException("invalid payer or contract");
            }
        }

        /** Ownership of new personal produce. No goods, prices, sales or tax are generated here. */
        public @Nullable UUID lotOwner() {
            return form == Form.INDEPENDENT && stage == Stage.SETTLED ? npc : null;
        }

        Person advance(Stage next,long tick) {
            if (form != Form.INDEPENDENT || !(stage == Stage.APPROVED && next == Stage.ARRIVING
                    || stage == Stage.ARRIVING && next == Stage.SETTLED))
                throw new IllegalStateException("invalid move-in transition");
            return new Person(npc,bed,work,workBlock,tick,profession,form,next,contract);
        }
    }

    static Person municipal(SettlementRoster.Town town, SettlementRoster.Resident employee) {
        var vacancy=town.vacancy(employee.vacancy());
        return new Person(employee.npc(), vacancy.bed(), vacancy.work(), vacancy.workBlock(), employee.invitedAt(),
                vacancy.role(), Form.MUNICIPAL, Stage.SETTLED, new Contract(employee.npc(),town.id(),null));
    }

    static CompoundTag write(Person person) {
        var n=new CompoundTag();
        n.putUUID("Npc",person.npc);
        n.putLong("Bed",person.bed);
        n.putLong("Work",person.work);
        n.putString("Block",person.workBlock);
        n.putLong("Since",person.since);
        n.putString("Profession",person.profession);
        n.putString("Form",person.form.name());
        n.putString("Stage",person.stage.name());
        if (person.contract!=null) {
            n.putUUID("Contract",person.contract.id);
            n.putUUID("Employer",person.contract.employer);
            n.putLong("PrivateChest",Objects.requireNonNull(person.contract.privateChest));
        } else n.putUUID("LotOwner",person.npc);
        return n;
    }

    static Person read(CompoundTag n) {
        Form form=Form.valueOf(n.getString("Form"));
        if (!n.hasUUID("Npc")) throw new IllegalArgumentException("missing resident identity");
        UUID npc=n.getUUID("Npc");
        Contract contract=null;
        if (form==Form.PRIVATE) {
            if (!n.hasUUID("Contract") || !n.hasUUID("Employer") || n.contains("LotOwner"))
                throw new IllegalArgumentException("invalid private contract or employer");
            contract=new Contract(n.getUUID("Contract"),n.getUUID("Employer"),SettlementData.number(n,"PrivateChest"));
        } else if (form!=Form.INDEPENDENT || n.contains("Employer") || n.contains("Contract") || n.contains("PrivateChest")
                || !n.hasUUID("LotOwner") || !npc.equals(n.getUUID("LotOwner"))) throw new IllegalArgumentException("invalid farm owner");
        Person person=new Person(npc,SettlementData.number(n,"Bed"),SettlementData.number(n,"Work"),n.getString("Block"),
                SettlementData.number(n,"Since"),n.getString("Profession"),form,Stage.valueOf(n.getString("Stage")),contract);
        if (!write(person).equals(n)) throw new IllegalArgumentException("unexpected residence fields");
        return person;
    }
}
