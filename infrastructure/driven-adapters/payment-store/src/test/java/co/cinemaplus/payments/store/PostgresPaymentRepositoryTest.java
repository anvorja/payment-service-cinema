package co.cinemaplus.payments.store;

import static org.assertj.core.api.Assertions.assertThat;

import co.cinemaplus.payments.model.payment.Buyer;
import co.cinemaplus.payments.model.payment.Charge;
import co.cinemaplus.payments.model.payment.Order;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentKind;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.Refund;
import co.cinemaplus.payments.model.payment.Transaction;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** El repositorio contra el mismo PostgreSQL que usa el servicio: índices únicos y bloqueo de fila de verdad. */
@Testcontainers
class PostgresPaymentRepositoryTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static final Duration HOLD = Duration.ofMillis(700);

    private static HikariDataSource dataSource;
    private static TransactionTemplate transaction;
    private static JdbcPaymentRepository payments;

    @BeforeAll
    static void createSchema() {
        final DatabaseSettings settings = new DatabaseSettings(url(), true);
        dataSource = (HikariDataSource) new DatabaseConfig().dataSource(settings);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new DatabaseConfig().schemaReady(dataSource, settings, transaction);
        payments = new JdbcPaymentRepository(JdbcClient.create(dataSource));
    }

    @AfterAll
    static void close() {
        dataSource.close();
    }

    @Test
    void whenTheSameOrderAsksToPayTwice_shouldKeepASingleCharge() {
        assertThat(payments.add(pending(1, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10)))).isTrue();
        assertThat(payments.add(pending(1, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10)))).isFalse();
    }

    @Test
    void whenTheResultAndTheRefundAreSaved_shouldReadThemBack() {
        final Payment payment = pending(2, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10));
        payments.add(payment);
        payments.update(new Payment(payment.id(), payment.reference(), payment.kind(), payment.buyer(), payment.charge(),
                payment.order(), PaymentStatus.VOIDED, new Transaction("tx-2", "CARD", "4242"),
                new Refund(Refund.Status.VOIDED, "Wompi anuló la transacción con tarjeta."), payment.createdAt()));

        final Payment found = payments.findByReference(payment.reference()).orElseThrow();

        assertThat(found.status()).isEqualTo(PaymentStatus.VOIDED);
        assertThat(found.transaction()).isEqualTo(new Transaction("tx-2", "CARD", "4242"));
        assertThat(found.refund().status()).isEqualTo(Refund.Status.VOIDED);
        assertThat(found.order()).isEqualTo(payment.order());
    }

    @Test
    void whenTheLinkExpiredWithoutATransaction_shouldNotReconcileIt() {
        final OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        payments.add(pending(3, now.minusMinutes(1)));
        payments.add(pending(4, now.plusMinutes(10)));

        assertThat(payments.findPending(now)).extracting(payment -> payment.order().id()).contains(4).doesNotContain(3);
    }

    @Test
    void whenTheWebhookAndTheReconcilerArriveTogether_shouldMakeTheSecondWait() throws Exception {
        payments.add(pending(5, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10)));
        final CountDownLatch locked = new CountDownLatch(1);

        final var holder = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
            payments.lockByOrder(5);
            locked.countDown();
            sleep(HOLD);
        }));
        locked.await(5, TimeUnit.SECONDS);
        final long start = System.nanoTime();
        transaction.executeWithoutResult(status -> payments.lockByOrder(5));
        final Duration waited = Duration.ofNanos(System.nanoTime() - start);
        holder.get(5, TimeUnit.SECONDS);

        assertThat(waited).isGreaterThan(HOLD.dividedBy(2));
    }

    private static Payment pending(int orderId, OffsetDateTime expiresAt) {
        return new Payment(UUID.randomUUID(), "cinemaplus-" + UUID.randomUUID(), PaymentKind.TICKETS,
                new Buyer(7, "ana@example.com"), new Charge("Boletas", 2_000_000, "COP", expiresAt),
                new Order(orderId, "{\"order_id\": %d}".formatted(orderId)), PaymentStatus.PENDING, null, null,
                OffsetDateTime.now(ZoneOffset.UTC));
    }

    private static String url() {
        return "postgresql://%s:%s@%s:%d/%s".formatted(POSTGRES.getUsername(), POSTGRES.getPassword(), POSTGRES.getHost(),
                POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT), POSTGRES.getDatabaseName());
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
