package co.cinemaplus.payments.usecase;

import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import co.cinemaplus.payments.model.payment.gateways.PaymentEvents;
import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import co.cinemaplus.payments.model.payment.gateways.UnitOfWork;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Los gateways del dominio, en memoria. */
class Fakes implements PaymentRepository, PaymentGateway, PaymentEvents, UnitOfWork {
    final List<Payment> payments = new ArrayList<>();
    final List<Payment> settled = new ArrayList<>();
    final List<String> voided = new ArrayList<>();
    final List<String> lookups = new ArrayList<>();
    TransactionOutcome remote;
    String refusal;
    /** La pasarela no responde a las consultas. */
    boolean down;

    @Override
    public boolean add(Payment payment) {
        return (payment.order() == null || findByOrder(payment.order().id()).isEmpty()) && payments.add(payment);
    }

    @Override
    public void update(Payment payment) {
        payments.replaceAll(p -> p.id().equals(payment.id()) ? payment : p);
    }

    @Override
    public Optional<Payment> findByOrder(int orderId) {
        return payments.stream().filter(p -> p.order() != null && p.order().id() == orderId).findFirst();
    }

    @Override
    public Optional<Payment> findByReference(String reference) {
        return payments.stream().filter(p -> p.reference().equals(reference)).findFirst();
    }

    @Override
    public Optional<Payment> lockByOrder(int orderId) {
        return findByOrder(orderId);
    }

    @Override
    public Optional<Payment> lockByReference(String reference) {
        return findByReference(reference);
    }

    @Override
    public List<Payment> findByEmail(String email) {
        return payments.stream().filter(p -> p.isOwnedBy(email)).toList();
    }

    @Override
    public List<Payment> findPending(OffsetDateTime expiringAfter) {
        return payments.stream().filter(p -> p.status() == PaymentStatus.PENDING).toList();
    }

    @Override
    public String checkoutUrl(Payment payment) {
        return "https://checkout/" + payment.reference();
    }

    @Override
    public Optional<TransactionOutcome> findTransaction(String transactionId) {
        lookups.add(transactionId);
        if (down) {
            throw new GatewayUnavailableException();
        }
        return Optional.ofNullable(remote);
    }

    @Override
    public Optional<TransactionOutcome> findLatestTransaction(String reference) {
        lookups.add(reference);
        return Optional.ofNullable(remote);
    }

    @Override
    public Optional<String> voidTransaction(String transactionId) {
        voided.add(transactionId);
        return Optional.ofNullable(refusal);
    }

    @Override
    public Optional<TransactionOutcome> readNotification(String body) {
        return Optional.ofNullable(remote);
    }

    @Override
    public void settled(Payment payment) {
        settled.add(payment);
    }

    @Override
    public void rejected(String orderContext, String reason) { }

    @Override
    public void discarded(String topic, String message, String error) { }

    @Override
    public <T> T execute(Supplier<T> action) {
        return action.get();
    }
}
