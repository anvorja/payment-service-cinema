package co.cinemaplus.payments;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentRepository {
    private static final String SELECT = """
            SELECT id, reference, kind, order_id, user_id, user_email, description, amount_in_cents, currency, status,
                   transaction_id, payment_method_type, last_four, expires_at, order_context::text AS order_context,
                   refund_status, refund_detail, created_at
            FROM payments
            """;

    private final JdbcClient db;

    PaymentRepository(JdbcClient db) {
        this.db = db;
    }

    /** Una compra tiene a lo sumo un cobro: si ya existe, no crea otro. */
    boolean insert(Payment p) {
        return db.sql("""
                INSERT INTO payments (id, reference, kind, order_id, user_id, user_email, description, amount_in_cents,
                                      currency, status, expires_at, order_context)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::json)
                ON CONFLICT (order_id) WHERE order_id IS NOT NULL DO NOTHING
                """)
                .params(p.id(), p.reference(), p.kind(), p.orderId(), p.userId(), p.userEmail(), p.description(),
                        p.amountInCents(), p.currency(), p.status(), p.expiresAt(), p.orderContext())
                .update() == 1;
    }

    Optional<Payment> byOrder(int orderId) {
        return one("WHERE order_id = ?", orderId);
    }

    Optional<Payment> byOrderForUpdate(int orderId) {
        return one("WHERE order_id = ? FOR UPDATE", orderId);
    }

    Optional<Payment> byReference(String reference) {
        return one("WHERE reference = ?", reference);
    }

    Optional<Payment> byReferenceForUpdate(String reference) {
        return one("WHERE reference = ? FOR UPDATE", reference);
    }

    List<Payment> byEmail(String email) {
        return db.sql(SELECT + "WHERE user_email = ? ORDER BY created_at DESC").param(email).query(Payment.class).list();
    }

    /** Pendientes que aún vale la pena consultar en Wompi. */
    List<Payment> pendingSince(OffsetDateTime horizon) {
        return db.sql(SELECT + "WHERE status = 'pending' AND (transaction_id IS NOT NULL OR expires_at > ?)")
                .param(horizon).query(Payment.class).list();
    }

    void saveOutcome(Payment p, String status, String transactionId, String methodType, String lastFour) {
        db.sql("""
                UPDATE payments SET status = ?, transaction_id = ?, payment_method_type = ?, last_four = ?,
                                    updated_at = now() WHERE id = ?
                """).params(status, transactionId, methodType, lastFour, p.id()).update();
    }

    void saveRefund(Payment p, String status, String refundStatus, String detail) {
        db.sql("UPDATE payments SET status = ?, refund_status = ?, refund_detail = ?, updated_at = now() WHERE id = ?")
                .params(status, refundStatus, detail, p.id()).update();
    }

    private Optional<Payment> one(String where, Object value) {
        return db.sql(SELECT + where).param(value).query(Payment.class).optional();
    }
}
