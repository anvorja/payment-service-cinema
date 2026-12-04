package co.cinemaplus.payments.usecase.createrecharge;

import co.cinemaplus.payments.model.exceptions.InvalidRechargeException;
import co.cinemaplus.payments.model.payment.Buyer;
import co.cinemaplus.payments.model.payment.Charge;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentKind;
import co.cinemaplus.payments.model.payment.PaymentPolicy;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Inicia la recarga de la tarjeta Cinema+. */
public class CreateRechargeUseCase {
    private static final int CENTS = 100;

    private final PaymentRepository payments;
    private final PaymentPolicy policy;
    private final Clock clock;

    public CreateRechargeUseCase(PaymentRepository payments, PaymentPolicy policy, Clock clock) {
        this.payments = payments;
        this.policy = policy;
        this.clock = clock;
    }

    public Payment create(String email, int amount) {
        if (amount < policy.minRecharge() || amount > policy.maxRecharge()) {
            throw new InvalidRechargeException(policy.minRecharge(), policy.maxRecharge());
        }
        final OffsetDateTime now = OffsetDateTime.now(clock);
        final Charge charge = new Charge("Recarga tarjeta Cinema+", amount * CENTS, policy.currency(),
                now.plus(policy.rechargeLifetime()));
        final Payment payment = new Payment(UUID.randomUUID(), policy.referencePrefix() + "-" + UUID.randomUUID(),
                PaymentKind.RECHARGE, new Buyer(null, email), charge, null, PaymentStatus.PENDING, null, null, now);
        payments.add(payment);
        return payment;
    }
}
