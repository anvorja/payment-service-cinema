package co.cinemaplus.payments;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.Optional;

/** Reglas de pagos, sin framework ni base de datos. */
final class PaymentRules {
    private PaymentRules() {}

    static int toCents(double amount) {
        return BigDecimal.valueOf(amount).movePointRight(2).setScale(0, RoundingMode.HALF_EVEN).intValueExact();
    }

    /**
     * Estado que toma un pago al recibir un resultado, o vacío si no cambia. Un pago solo avanza una vez: el
     * webhook, la verificación y el reconciliador pueden llegar los tres. Un monto que no coincide es "error":
     * nunca se entregan boletas por menos de su precio.
     */
    static Optional<String> settledStatus(Payment p, Outcome o) {
        if (p.isFinal()) return Optional.empty();
        if (o.amountInCents() != p.amountInCents() || !o.currency().equals(p.currency())) return Optional.of("error");
        return o.status().equals(p.status()) ? Optional.empty() : Optional.of(o.status());
    }

    /** Lo que ve la persona: un enlace que venció sin ninguna transacción es "expired". */
    static String viewStatus(Payment p, OffsetDateTime now) {
        boolean abandoned = !p.isFinal() && p.transactionId() == null && !now.isBefore(p.expiresAt());
        return abandoned ? "expired" : p.status();
    }
}
