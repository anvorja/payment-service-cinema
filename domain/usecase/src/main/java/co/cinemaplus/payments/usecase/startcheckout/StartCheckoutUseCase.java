package co.cinemaplus.payments.usecase.startcheckout;

import co.cinemaplus.payments.model.payment.Charge;
import co.cinemaplus.payments.model.payment.CheckoutOrder;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentKind;
import co.cinemaplus.payments.model.payment.PaymentPolicy;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Crea el cobro de una compra. Pedirlo otra vez no crea otro. */
public class StartCheckoutUseCase {
    private static final int MAX_DESCRIPTION = 255;

    private final PaymentRepository payments;
    private final PaymentPolicy policy;
    private final Clock clock;

    public StartCheckoutUseCase(PaymentRepository payments, PaymentPolicy policy, Clock clock) {
        this.payments = payments;
        this.policy = policy;
        this.clock = clock;
    }

    public boolean start(CheckoutOrder checkout) {
        final Charge charge = new Charge(describe(checkout), toCents(checkout.amount()), policy.currency(),
                checkout.expiresAt());
        return payments.add(new Payment(UUID.randomUUID(), policy.referencePrefix() + "-" + UUID.randomUUID(),
                PaymentKind.TICKETS, checkout.buyer(), charge, checkout.order(), PaymentStatus.PENDING, null, null,
                OffsetDateTime.now(clock)));
    }

    private static String describe(CheckoutOrder checkout) {
        final String unit = checkout.quantity() == 1 ? "boleta" : "boletas";
        final String text = "%d %s · %s".formatted(checkout.quantity(), unit, checkout.title());
        return text.length() <= MAX_DESCRIPTION ? text : text.substring(0, MAX_DESCRIPTION);
    }

    private static int toCents(BigDecimal amount) {
        return amount.movePointRight(2).setScale(0, RoundingMode.HALF_EVEN).intValueExact();
    }
}
