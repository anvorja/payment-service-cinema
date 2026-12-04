package co.cinemaplus.payments.usecase.verifypayment;

import co.cinemaplus.payments.model.exceptions.PaymentNotFoundException;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import co.cinemaplus.payments.usecase.settlepayment.SettlePaymentUseCase;

/** La persona vuelve de pagar: se consulta su transacción y se aplica el resultado. */
public class VerifyPaymentUseCase {
    private final PaymentGateway gateway;
    private final PaymentRepository payments;
    private final SettlePaymentUseCase settlePayment;

    public VerifyPaymentUseCase(PaymentGateway gateway, PaymentRepository payments, SettlePaymentUseCase settlePayment) {
        this.gateway = gateway;
        this.payments = payments;
        this.settlePayment = settlePayment;
    }

    public Payment verify(String email, String transactionId) {
        final TransactionOutcome outcome = gateway.findTransaction(transactionId)
                .filter(found -> payments.findByReference(found.reference()).filter(p -> p.isOwnedBy(email)).isPresent())
                .orElseThrow(PaymentNotFoundException::new);
        return settlePayment.settle(outcome).orElseThrow(PaymentNotFoundException::new);
    }
}
