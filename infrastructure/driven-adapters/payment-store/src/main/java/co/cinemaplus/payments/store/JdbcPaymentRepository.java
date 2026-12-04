package co.cinemaplus.payments.store;

import co.cinemaplus.payments.model.payment.Buyer;
import co.cinemaplus.payments.model.payment.Charge;
import co.cinemaplus.payments.model.payment.Order;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentKind;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.Refund;
import co.cinemaplus.payments.model.payment.Transaction;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPaymentRepository implements PaymentRepository {
    private static final String SELECT = "SELECT *, order_context::text AS context FROM payments ";
    private static final String BY_ORDER = SELECT + "WHERE order_id = ?";
    private static final String BY_REFERENCE = SELECT + "WHERE reference = ?";
    private static final String FOR_UPDATE = " FOR UPDATE";

    private final JdbcClient db;

    public JdbcPaymentRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public boolean add(Payment payment) {
        final Order order = payment.order();
        return db.sql("""
                INSERT INTO payments (id, reference, kind, order_id, user_id, user_email, description, amount_in_cents,
                                      currency, status, expires_at, order_context)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::json)
                ON CONFLICT (order_id) WHERE order_id IS NOT NULL DO NOTHING
                """)
                .params(payment.id(), payment.reference(), toColumn(payment.kind()), order == null ? null : order.id(),
                        payment.buyer().id(), payment.buyer().email(), payment.charge().description(),
                        payment.charge().amountInCents(), payment.charge().currency(), toColumn(payment.status()),
                        payment.charge().expiresAt(), order == null ? null : order.context())
                .update() == 1;
    }

    @Override
    public void update(Payment payment) {
        final Transaction transaction = payment.transaction();
        final Refund refund = payment.refund();
        db.sql("""
                UPDATE payments SET status = ?, transaction_id = ?, payment_method_type = ?, last_four = ?,
                                    refund_status = ?, refund_detail = ?, updated_at = now()
                WHERE id = ?
                """)
                .params(toColumn(payment.status()), transaction == null ? null : transaction.id(),
                        transaction == null ? null : transaction.methodType(),
                        transaction == null ? null : transaction.lastFour(),
                        refund == null ? null : toColumn(refund.status()), refund == null ? null : refund.detail(),
                        payment.id())
                .update();
    }

    @Override
    public Optional<Payment> findByOrder(int orderId) {
        return findOne(BY_ORDER, orderId);
    }

    @Override
    public Optional<Payment> findByReference(String reference) {
        return findOne(BY_REFERENCE, reference);
    }

    @Override
    public Optional<Payment> lockByOrder(int orderId) {
        return findOne(BY_ORDER + FOR_UPDATE, orderId);
    }

    @Override
    public Optional<Payment> lockByReference(String reference) {
        return findOne(BY_REFERENCE + FOR_UPDATE, reference);
    }

    @Override
    public List<Payment> findByEmail(String email) {
        return db.sql(SELECT + "WHERE user_email = ? ORDER BY created_at DESC").param(email)
                .query(JdbcPaymentRepository::toPayment).list();
    }

    @Override
    public List<Payment> findPending(OffsetDateTime expiringAfter) {
        return db.sql(SELECT + "WHERE status = 'pending' AND (transaction_id IS NOT NULL OR expires_at > ?)")
                .param(expiringAfter).query(JdbcPaymentRepository::toPayment).list();
    }

    private Optional<Payment> findOne(String sql, Object value) {
        return db.sql(sql).param(value).query(JdbcPaymentRepository::toPayment).optional();
    }

    private static Payment toPayment(ResultSet row, int index) throws SQLException {
        final Integer orderId = row.getObject("order_id", Integer.class);
        final String transactionId = row.getString("transaction_id");
        final String refund = row.getString("refund_status");
        return new Payment(row.getObject("id", UUID.class), row.getString("reference"),
                PaymentKind.valueOf(toName(row.getString("kind"))),
                new Buyer(row.getObject("user_id", Integer.class), row.getString("user_email")),
                new Charge(row.getString("description"), row.getInt("amount_in_cents"), row.getString("currency"),
                        row.getObject("expires_at", OffsetDateTime.class)),
                orderId == null ? null : new Order(orderId, row.getString("context")),
                PaymentStatus.valueOf(toName(row.getString("status"))),
                transactionId == null ? null
                        : new Transaction(transactionId, row.getString("payment_method_type"), row.getString("last_four")),
                refund == null ? null : new Refund(Refund.Status.valueOf(toName(refund)), row.getString("refund_detail")),
                row.getObject("created_at", OffsetDateTime.class));
    }

    private static String toColumn(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static String toName(String column) {
        return column.toUpperCase(Locale.ROOT);
    }
}
