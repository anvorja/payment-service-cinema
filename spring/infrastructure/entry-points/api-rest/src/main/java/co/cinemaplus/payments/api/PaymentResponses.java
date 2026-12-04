package co.cinemaplus.payments.api;

import co.cinemaplus.payments.model.payment.Order;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.Refund;
import co.cinemaplus.payments.model.payment.Transaction;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;

final class PaymentResponses {
    private static final double CENTS = 100;

    private PaymentResponses() { }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    record PaymentView(String id, String reference, String kind, Integer orderId, String description, double amount,
                       String currency, String status, String transactionId, String paymentMethodType, String lastFour,
                       String refundStatus, OffsetDateTime expiresAt, OffsetDateTime createdAt) {

        static PaymentView of(Payment payment) {
            final Optional<Transaction> transaction = Optional.ofNullable(payment.transaction());
            return new PaymentView(payment.id().toString(), payment.reference(), lower(payment.kind()),
                    Optional.ofNullable(payment.order()).map(Order::id).orElse(null), payment.charge().description(),
                    payment.charge().amountInCents() / CENTS, payment.charge().currency(),
                    payment.isExpired(OffsetDateTime.now()) ? "expired" : lower(payment.status()),
                    transaction.map(Transaction::id).orElse(null), transaction.map(Transaction::methodType).orElse(null),
                    transaction.map(Transaction::lastFour).orElse(null),
                    Optional.ofNullable(payment.refund()).map(Refund::status).map(PaymentResponses::lower).orElse(null),
                    payment.charge().expiresAt(), payment.createdAt());
        }
    }

    /** checkoutUrl: solo mientras se pueda pagar. */
    record CheckoutView(@JsonUnwrapped PaymentView payment, String checkoutUrl) { }

    record RefundView(String reference, String refundStatus, String detail) {
        private static final String NOTHING = "No hubo cobro aprobado: no hay nada que devolver.";

        static RefundView of(Optional<Payment> payment) {
            final Optional<Refund> refund = payment.map(Payment::refund);
            return new RefundView(payment.map(Payment::reference).orElse(null),
                    refund.map(Refund::status).map(PaymentResponses::lower).orElse(null),
                    refund.map(Refund::detail).orElse(NOTHING));
        }
    }
}
