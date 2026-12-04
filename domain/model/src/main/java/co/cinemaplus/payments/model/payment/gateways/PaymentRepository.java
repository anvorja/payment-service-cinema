package co.cinemaplus.payments.model.payment.gateways;

import co.cinemaplus.payments.model.payment.Payment;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository {
    /** Una compra tiene a lo sumo un cobro: devuelve false si ya existía. */
    boolean add(Payment payment);

    void update(Payment payment);

    Optional<Payment> findByOrder(int orderId);

    Optional<Payment> findByReference(String reference);

    /** Lee el pago y lo bloquea hasta que termine la transacción. */
    Optional<Payment> lockByOrder(int orderId);

    /** Lee el pago y lo bloquea hasta que termine la transacción. */
    Optional<Payment> lockByReference(String reference);

    List<Payment> findByEmail(String email);

    /** Pendientes con una transacción en curso o que vencen después de la fecha dada. */
    List<Payment> findPending(OffsetDateTime expiringAfter);
}
