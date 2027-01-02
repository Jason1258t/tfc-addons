package frontier;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * R2 P0, #1257: pure validator of one sale to the signed delivery address.
 * No account, warehouse, transport or world mutator lives here. The caller must
 * obtain actual observations from those authorities, atomically protect them and
 * commit the next revision with the receipt. In particular a returned Result is
 * not permission to mint items or debit an account a second time.
 */
public final class DoorSaleContract {
    // P0 one delivery line: existing CourierJob accepts at most 99 items.
    // One hold per accepted partial operation still leaves room for final return.
    private static final int MAX_QUANTITY = 99;
    private static final int MAX_RECEIPTS = 256;
    private static final UUID ZERO = new UUID(0, 0);

    private DoorSaleContract() {}

    public enum Phase { QUOTED, RESERVED, IN_TRANSIT, HELD, CLOSED }
    public enum Action { RESERVE, PICKUP, ACCEPT, MANUAL_ACCEPT, HOLD, CANCEL_RESERVED, RETURN_AND_CANCEL }

    public record Terms(UUID contract, UUID lot, UUID seller, UUID buyer, String source, String door,
                        int quantity, long unitSpur) {
        public Terms {
            require(validId(contract) && validId(lot) && validId(seller) && validId(buyer)
                    && !seller.equals(buyer), "Invalid parties or lot");
            require(validText(source) && validText(door) && !source.equals(door), "Invalid delivery addresses");
            require(quantity > 0 && quantity <= MAX_QUANTITY && unitSpur > 0, "Invalid quote");
            Math.multiplyExact((long) quantity, unitSpur);
        }
        long price(int count) { return Math.multiplyExact((long) count, unitSpur); }
    }

    /** Exact operation identity; revision is the CAS token that the adapter must enforce. */
    public record Command(UUID nonce, UUID contract, UUID lot, UUID actor, int revision,
                          Action action, int quantity, String address, String reason) {
        public Command {
            require(validId(nonce) && validId(contract) && validId(lot) && validId(actor)
                    && revision >= 0 && action != null && quantity >= 0
                    && validText(address) && validText(reason), "Invalid operation");
        }
    }

    /** Server-derived permissions and operation-bound approvals, never unchecked client flags. */
    public record Authority(UUID actor, boolean authenticated, boolean mayAct,
                            boolean sellerApproved, boolean buyerApproved, boolean separatePartialApproval) {}

    /**
     * Actual observations of the protected account/lot/bin slice. Free balances
     * are supplied by the existing authorities, not initialized by this class.
     * acceptedForContract is the already observed cumulative acceptance, not an
     * inventory replica. capacityFree excludes space already occupied or reserved.
     */
    public record Balances(int sellerFree, int reservedGoods, int cargo, int acceptedForContract,
                           int capacityFree, int reservedCapacity,
                           long buyerFreeSpur, long heldSpur, long sellerFreeSpur) {
        public Balances {
            require(sellerFree >= 0 && reservedGoods >= 0 && cargo >= 0 && acceptedForContract >= 0
                    && capacityFree >= 0 && reservedCapacity >= 0 && buyerFreeSpur >= 0 && heldSpur >= 0
                    && sellerFreeSpur >= 0, "Negative observed balance");
        }
    }

    /**
     * The adapter must independently prove identity, ownership/preservation of
     * components, signed address and actual physical move, protected funds and
     * before/after reads. A display-only mirror is not isolated spendable funds.
     * RESERVE is the only operation not requiring a physical move.
     */
    public record Observation(UUID contract, UUID lot, UUID seller, UUID buyer, String source, String door, String address,
                              boolean lotAndAddressVerified, boolean fundsIsolated,
                              boolean actualMoveVerified, Balances before, Balances after) {}

    public record Receipt(Command command, Authority authority, Observation observation, Phase phase,
                          int reserved, int cargo, int accepted, int cancelled, long held, long paid) {}

    public static final class State {
        private final Terms terms;
        private final Phase phase;
        private final int reserved, cargo, accepted, cancelled;
        private final List<Receipt> receipts;

        private State(Terms terms, Phase phase, int reserved, int cargo, int accepted, int cancelled,
                      List<Receipt> receipts) {
            this.terms = terms;
            this.phase = phase;
            this.reserved = reserved;
            this.cargo = cargo;
            this.accepted = accepted;
            this.cancelled = cancelled;
            this.receipts = List.copyOf(receipts);
        }

        public Terms terms() { return terms; }
        public Phase phase() { return phase; }
        public int revision() { return receipts.size(); }
        public int reserved() { return reserved; }
        public int cargo() { return cargo; }
        public int accepted() { return accepted; }
        public int cancelled() { return cancelled; }
        public long held() { return terms.price(Math.addExact(reserved, cargo)); }
        public long paid() { return terms.price(accepted); }
        public List<Receipt> receipts() { return receipts; }
    }

    public record Result(State state, Receipt receipt, boolean replay) {}

    public static State quote(Terms terms) {
        Objects.requireNonNull(terms);
        return new State(terms, Phase.QUOTED, 0, 0, 0, 0, List.of());
    }

    /** Restore only from a protected, ordered receipt journal. Corruption fails closed. */
    public static State restore(Terms terms, List<Receipt> journal) {
        Objects.requireNonNull(journal);
        require(journal.size() <= MAX_RECEIPTS, "Receipt journal bound exceeded");
        State state = quote(terms);
        for (Receipt stored : journal) {
            Objects.requireNonNull(stored);
            Result verified = verify(state, stored.command(), stored.authority(), stored.observation());
            require(!verified.replay() && verified.receipt().equals(stored), "Inconsistent receipt journal");
            state = verified.state();
        }
        return state;
    }

    /**
     * Verify one revision and its *observed* effects. A replay returns the exact
     * prior receipt without accepting or applying a second observation. A missing
     * or mismatched observation never commits the state. If outcome is unknown,
     * an authorized reconciler may record HOLD (no economic effect), not infer loss or retry.
     */
    public static Result verify(State state, Command op, Authority authority, Observation proof) {
        Objects.requireNonNull(state);
        Objects.requireNonNull(op);
        Terms t = state.terms;
        require(authority != null && authority.authenticated && op.actor.equals(authority.actor), "Unknown actor");
        require(t.contract.equals(op.contract) && t.lot.equals(op.lot), "Wrong contract or lot");
        require(authority.mayAct, "Permission revoked");
        for (Receipt prior : state.receipts) {
            if (prior.command.nonce.equals(op.nonce)) {
                require(prior.command.equals(op), "Nonce occupied by another operation");
                return new Result(state, prior, true);
            }
        }
        require(op.revision == state.revision() && state.revision() < MAX_RECEIPTS, "Stale revision or full journal");
        require(state.phase != Phase.CLOSED, "Closed sale");
        int reserved = state.reserved, cargo = state.cargo, accepted = state.accepted, cancelled = state.cancelled;
        int n = op.quantity;
        Phase phase;
        Delta delta;
        switch (op.action) {
            case RESERVE -> {
                require(state.phase == Phase.QUOTED && n == t.quantity && at(op, t.source)
                        && authority.sellerApproved && authority.buyerApproved, "Unsigned or wrong reservation");
                reserved = n;
                phase = Phase.RESERVED;
                delta = new Delta(-n, n, 0, 0, -n, n, -t.price(n), t.price(n), 0);
            }
            case PICKUP -> {
                require(state.phase == Phase.RESERVED && n == reserved && n > 0 && at(op, t.source)
                        && authority.sellerApproved, "Wrong pickup or permission");
                reserved = 0;
                cargo = n;
                phase = Phase.IN_TRANSIT;
                delta = new Delta(0, -n, n, 0, 0, 0, 0, 0, 0);
            }
            case ACCEPT, MANUAL_ACCEPT -> {
                boolean manual = op.action == Action.MANUAL_ACCEPT;
                require(at(op, t.door) && authority.buyerApproved, "Delivery not accepted at signed door");
                if (manual) require((state.phase == Phase.RESERVED || state.phase == Phase.HELD)
                        && cargo == 0 && reserved > 0 && authority.sellerApproved, "No manual source reservation");
                else require((state.phase == Phase.IN_TRANSIT || state.phase == Phase.HELD)
                        && cargo > 0 && reserved == 0, "No actual cargo");
                int available = manual ? reserved : cargo;
                require(n > 0 && n <= available, "Invalid delivered quantity");
                if (n < available) require(authority.sellerApproved && authority.buyerApproved
                        && authority.separatePartialApproval, "Partial delivery not separately approved");
                if (manual) reserved -= n;
                else cargo -= n;
                accepted = Math.addExact(accepted, n);
                phase = reserved + cargo == 0 ? Phase.CLOSED : manual ? Phase.RESERVED : Phase.IN_TRANSIT;
                delta = new Delta(0, manual ? -n : 0, manual ? 0 : -n, n, 0, -n, 0, -t.price(n), t.price(n));
            }
            case HOLD -> {
                require((state.phase == Phase.RESERVED || state.phase == Phase.IN_TRANSIT) && n == 0 && proof == null,
                        "Hold cannot claim a transfer or create repeated holds");
                phase = Phase.HELD;
                delta = null;
            }
            case CANCEL_RESERVED -> {
                require((state.phase == Phase.RESERVED || state.phase == Phase.HELD) && cargo == 0
                        && n == reserved && n > 0 && at(op, t.source)
                        && authority.sellerApproved && authority.buyerApproved, "Reservation cannot be cancelled");
                reserved = 0;
                cancelled = Math.addExact(cancelled, n);
                phase = Phase.CLOSED;
                delta = new Delta(n, -n, 0, 0, n, -n, t.price(n), -t.price(n), 0);
            }
            case RETURN_AND_CANCEL -> {
                require((state.phase == Phase.IN_TRANSIT || state.phase == Phase.HELD) && reserved == 0
                        && n == cargo && n > 0 && at(op, t.source)
                        && authority.sellerApproved && authority.buyerApproved, "Actual return required");
                cargo = 0;
                cancelled = Math.addExact(cancelled, n);
                phase = Phase.CLOSED;
                delta = new Delta(n, 0, -n, 0, n, -n, t.price(n), -t.price(n), 0);
            }
            default -> throw new IllegalStateException("Unknown operation");
        }
        require((long) reserved + cargo + accepted + cancelled == t.quantity, "Quantity reconciliation failed");
        long held = t.price(Math.addExact(reserved, cargo));
        long paid = t.price(accepted);
        require(Math.addExact(Math.addExact(held, paid), t.price(cancelled)) == t.price(t.quantity), "Money reconciliation failed");
        if (delta != null) verifyObservation(state, op, proof, delta, reserved, cargo, accepted, held);
        Receipt receipt = new Receipt(op, authority, proof, phase, reserved, cargo, accepted, cancelled, held, paid);
        List<Receipt> journal = new ArrayList<>(state.receipts);
        journal.add(receipt);
        return new Result(new State(t, phase, reserved, cargo, accepted, cancelled, journal), receipt, false);
    }

    private static void verifyObservation(State state, Command op, Observation proof, Delta delta,
                                          int reserved, int cargo, int accepted, long held) {
        Terms t = state.terms;
        require(proof != null && t.contract.equals(proof.contract) && t.lot.equals(proof.lot)
                && t.seller.equals(proof.seller) && t.buyer.equals(proof.buyer) && t.source.equals(proof.source) && t.door.equals(proof.door)
                && op.address.equals(proof.address)
                && proof.lotAndAddressVerified && proof.fundsIsolated && proof.before != null && proof.after != null,
                "Missing protected physical/account observation");
        boolean needsMove = op.action == Action.PICKUP || op.action == Action.ACCEPT
                || op.action == Action.MANUAL_ACCEPT || op.action == Action.RETURN_AND_CANCEL;
        require(!needsMove || proof.actualMoveVerified, "Actual physical move not observed");
        Balances before = proof.before, after = proof.after;
        require(before.reservedGoods == state.reserved && before.cargo == state.cargo
                && before.acceptedForContract == state.accepted && before.heldSpur == state.held()
                && before.reservedCapacity == state.reserved + state.cargo, "Before-state differs from receipt");
        require(delta.apply(before).equals(after), "Observed deltas do not reconcile");
        require(after.reservedGoods == reserved && after.cargo == cargo && after.acceptedForContract == accepted
                && after.reservedCapacity == reserved + cargo && after.heldSpur == held, "After-state differs from receipt");
    }

    private record Delta(int sellerFree, int reserved, int cargo, int accepted, int freeCapacity,
                         int reservedCapacity, long buyerSpur, long heldSpur, long sellerSpur) {
        Balances apply(Balances b) {
            return new Balances(Math.addExact(b.sellerFree, sellerFree), Math.addExact(b.reservedGoods, reserved),
                    Math.addExact(b.cargo, cargo), Math.addExact(b.acceptedForContract, accepted),
                    Math.addExact(b.capacityFree, freeCapacity), Math.addExact(b.reservedCapacity, reservedCapacity),
                    Math.addExact(b.buyerFreeSpur, buyerSpur), Math.addExact(b.heldSpur, heldSpur),
                    Math.addExact(b.sellerFreeSpur, sellerSpur));
        }
    }

    private static boolean at(Command op, String address) { return address.equals(op.address); }
    private static boolean validId(UUID id) { return id != null && !ZERO.equals(id); }
    private static boolean validText(String value) { return value != null && !value.isBlank() && value.length() <= 256; }
    private static void require(boolean valid, String reason) { if (!valid) throw new IllegalArgumentException(reason); }
}
