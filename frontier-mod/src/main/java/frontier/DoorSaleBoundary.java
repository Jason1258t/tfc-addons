package frontier;

import java.util.List;
import java.util.UUID;
import static frontier.DoorSaleContract.*;

/**
 * Read-only server boundary for R2 P0. No production Owner is registered:
 * the existing sale/courier/payment authorities don't yet share a durable
 * transaction owner. There is deliberately no "ready to debit" result.
 */
final class DoorSaleBoundary {
    enum Status { REPLAY, FORBIDDEN, CONFLICT, RECONCILE, BRIDGE_REQUIRED, UNAVAILABLE }
    enum JournalStatus { RECONCILED, IN_DOUBT, UNAVAILABLE }

    /** Must be read by the trusted server owner, not deserialized from a request. */
    record Snapshot(JournalStatus status, Terms terms, List<Receipt> receipts) {
        Snapshot {
            if (receipts != null) receipts = List.copyOf(receipts);
        }
    }

    interface Owner {
        // Resolve current permissions for the exact command from the authenticated server session.
        Authority authority(UUID authenticatedActor, Command operation);
        // Read the single authoritative, durable contract journal and any outstanding intent,
        // under its own consistency guard. Missing data is not proof of no earlier mutation.
        Snapshot read(UUID contract);
    }

    record Decision(Status status, Receipt receipt) {}

    private DoorSaleBoundary() {}

    /**
     * No supplied authority flags, receipt or balances in request arguments.
     * The caller must take authenticatedActor from ServerPlayer, never a payload.
     * REPLAY is informational only and must not reissue any physical operation.
     * Until the real bridge exists, even a fresh, authorized request is rejected.
     */
    static Decision inspect(Owner owner, UUID authenticatedActor, Command operation) {
        if (authenticatedActor == null || operation == null || !authenticatedActor.equals(operation.actor()))
            return deny(Status.FORBIDDEN);
        if (owner == null) return deny(Status.UNAVAILABLE);
        try {
            Authority auth = owner.authority(authenticatedActor, operation);
            if (auth == null || !authenticatedActor.equals(auth.actor()) || !auth.authenticated() || !auth.mayAct())
                return deny(Status.FORBIDDEN);
            Snapshot snapshot = owner.read(operation.contract());
            if (snapshot == null || snapshot.status() == null || snapshot.status() == JournalStatus.UNAVAILABLE)
                return deny(Status.UNAVAILABLE);
            // Do not infer either success or failure from a missing receipt if an intent exists.
            if (snapshot.status() == JournalStatus.IN_DOUBT) return deny(Status.RECONCILE);
            if (snapshot.terms() == null || snapshot.receipts() == null
                    || !operation.contract().equals(snapshot.terms().contract())
                    || !operation.lot().equals(snapshot.terms().lot()))
                return deny(Status.CONFLICT);
            State state = DoorSaleContract.restore(snapshot.terms(), snapshot.receipts());
            for (Receipt receipt : state.receipts()) {
                if (!receipt.command().nonce().equals(operation.nonce())) continue;
                if (!receipt.command().equals(operation)) return deny(Status.CONFLICT);
                // Recheck the live actor's authorization through the reducer; no proof or write.
                Result result = DoorSaleContract.verify(state, operation, auth, null);
                return result.replay() ? new Decision(Status.REPLAY, result.receipt()) : deny(Status.RECONCILE);
            }
            if (operation.revision() != state.revision() || state.phase() == Phase.CLOSED)
                return deny(Status.CONFLICT);
            return deny(Status.BRIDGE_REQUIRED);
        } catch (RuntimeException uncertain) {
            // Corrupt journal, lost read, or resolver exception must never unlock a payment.
            return deny(Status.RECONCILE);
        }
    }

    private static Decision deny(Status status) { return new Decision(status, null); }
}
