package co.cinemaplus.payments.usecase.findpayments;

import co.cinemaplus.payments.model.exceptions.PaymentNotFoundException;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** Consultas de quien paga: solo ve lo suyo. */
public class FindPaymentsUseCase {
    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final Clock clock;

    public FindPaymentsUseCase(PaymentRepository payments, PaymentGateway gateway, Clock clock) {
        this.payments = payments;
        this.gateway = gateway;
        this.clock = clock;
    }

    public List<Payment> byOwner(String email) {
        return payments.findByEmail(email);
    }

    public Payment byOrder(int orderId, String email) {
        return payments.findByOrder(orderId).filter(payment -> payment.isOwnedBy(email))
                .orElseThrow(PaymentNotFoundException::new);
    }

    /** Solo mientras se pueda pagar. */
    public Optional<String> checkoutUrl(Payment payment) {
        return Optional.of(payment).filter(p -> p.isPayable(OffsetDateTime.now(clock))).map(gateway::checkoutUrl);
    }
}
