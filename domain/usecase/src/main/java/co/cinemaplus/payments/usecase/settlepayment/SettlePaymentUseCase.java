package co.cinemaplus.payments.usecase.settlepayment;

import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import co.cinemaplus.payments.model.payment.gateways.PaymentEvents;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import co.cinemaplus.payments.model.payment.gateways.UnitOfWork;
import java.util.Optional;

/**
 * Aplica lo que dice la pasarela. El resultado llega por varios caminos a la vez: el bloqueo del pago hace que
 * solo uno lo anuncie, y el anuncio se guarda junto con el pago.
 */
public class SettlePaymentUseCase {
    private final PaymentRepository payments;
    private final PaymentEvents events;
    private final UnitOfWork unitOfWork;

    public SettlePaymentUseCase(PaymentRepository payments, PaymentEvents events, UnitOfWork unitOfWork) {
        this.payments = payments;
        this.events = events;
        this.unitOfWork = unitOfWork;
    }

    /** Vacío si la referencia no es nuestra: otra aplicación usa el mismo comercio. */
    public Optional<Payment> settle(TransactionOutcome outcome) {
        return unitOfWork.execute(() -> payments.lockByReference(outcome.reference())
                .map(payment -> payment.apply(outcome).map(updated -> save(payment, updated)).orElse(payment)));
    }

    private Payment save(Payment previous, Payment updated) {
        payments.update(updated);
        if (updated.isForTickets() && updated.status() != previous.status()) {
            events.settled(updated);
        }
        return updated;
    }
}
