package co.cinemaplus.payments.usecase.reconcilepayments;

import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentPolicy;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import co.cinemaplus.payments.usecase.settlepayment.SettlePaymentUseCase;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;

/** Consulta los pagos pendientes, por si no llegó el aviso ni la persona volvió. */
public class ReconcilePaymentsUseCase {
    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final SettlePaymentUseCase settlePayment;
    private final PaymentPolicy policy;
    private final Clock clock;

    public ReconcilePaymentsUseCase(PaymentRepository payments, PaymentGateway gateway,
                                    SettlePaymentUseCase settlePayment, PaymentPolicy policy, Clock clock) {
        this.payments = payments;
        this.gateway = gateway;
        this.settlePayment = settlePayment;
        this.policy = policy;
        this.clock = clock;
    }

    public void reconcile() {
        payments.findPending(OffsetDateTime.now(clock).minus(policy.reconcileGrace()))
                .forEach(payment -> lookUp(payment).ifPresent(settlePayment::settle));
    }

    private Optional<TransactionOutcome> lookUp(Payment payment) {
        return payment.transaction() == null
                ? gateway.findLatestTransaction(payment.reference())
                : gateway.findTransaction(payment.transaction().id());
    }
}
