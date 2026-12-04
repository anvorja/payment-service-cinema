package co.cinemaplus.payments.model.payment;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Un cobro. {@code order}, {@code transaction} y {@code refund} son nulos mientras no existan. */
public record Payment(UUID id, String reference, PaymentKind kind, Buyer buyer, Charge charge, Order order,
                      PaymentStatus status, Transaction transaction, Refund refund, OffsetDateTime createdAt) {

    /**
     * Aplica un resultado de la pasarela. Un pago solo avanza una vez: el aviso, la verificación y el
     * reconciliador pueden llegar los tres. Vacío si no cambia nada.
     */
    public Optional<Payment> apply(TransactionOutcome outcome) {
        final PaymentStatus next = statusAfter(outcome);
        if (next == status && transaction != null) {
            return Optional.empty();
        }
        return Optional.of(with(next, transaction != null ? transaction : outcome.transaction(), refund));
    }

    /** Un monto o una moneda distintos son un error: nunca se entregan boletas por menos de su precio. */
    private PaymentStatus statusAfter(TransactionOutcome outcome) {
        if (status.isFinal()) {
            return status;
        }
        final boolean sameAmount = outcome.amountInCents() == charge.amountInCents()
                && outcome.currency().equals(charge.currency());
        return sameAmount ? outcome.status() : PaymentStatus.ERROR;
    }

    public Payment refunded(Refund result) {
        final boolean voided = result.status() == Refund.Status.VOIDED;
        return with(voided ? PaymentStatus.VOIDED : status, transaction, result);
    }

    public boolean isOwnedBy(String email) {
        return buyer.email().equals(email);
    }

    public boolean isForTickets() {
        return kind == PaymentKind.TICKETS;
    }

    /** El enlace venció sin que empezara ninguna transacción: no se cobró nada. */
    public boolean isExpired(OffsetDateTime now) {
        return isUntouched() && !now.isBefore(charge.expiresAt());
    }

    public boolean isPayable(OffsetDateTime now) {
        return isUntouched() && now.isBefore(charge.expiresAt());
    }

    private boolean isUntouched() {
        return status == PaymentStatus.PENDING && transaction == null;
    }

    private Payment with(PaymentStatus newStatus, Transaction newTransaction, Refund newRefund) {
        return new Payment(id, reference, kind, buyer, charge, order, newStatus, newTransaction, newRefund, createdAt);
    }
}
