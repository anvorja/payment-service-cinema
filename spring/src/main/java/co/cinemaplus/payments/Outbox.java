package co.cinemaplus.payments;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Eventos pendientes de publicar. Se guardan en la misma transacción que el cambio que anuncian; un hilo los
 * publica en orden y reintenta si Kafka está caído. Un evento puede repetirse, nunca perderse.
 */
@Component
public class Outbox {
    private record Row(long id, String topic, String payload) {}

    private static final Logger log = LoggerFactory.getLogger(Outbox.class);
    private static final int POLL_SECONDS = 3;
    private static final int BATCH = 50;
    /** La misma clave que la versión en Python: solo un proceso publica a la vez. */
    private static final long LOCK_KEY = 72_003_002;

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final boolean enabled;
    private final Semaphore signal = new Semaphore(0);
    private volatile Thread publisher;

    Outbox(JdbcClient db, TransactionTemplate tx, KafkaTemplate<String, String> kafka, Settings settings) {
        this.db = db;
        this.tx = tx;
        this.kafka = kafka;
        this.enabled = settings.kafka().configured();
    }

    void add(String topic, JsonNode payload) {
        db.sql("INSERT INTO payment_outbox (topic, payload) VALUES (?, ?::json)").params(topic, payload.toString()).update();
    }

    /** Publica ya, sin esperar a la siguiente revisión. Se llama después del commit. */
    void wake() {
        signal.release();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (enabled) publisher = Thread.ofPlatform().name("outbox").daemon().start(this::run);
    }

    @PreDestroy
    void stop() {
        if (publisher != null) publisher.interrupt();
    }

    private void run() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                if (Integer.valueOf(BATCH).equals(tx.execute(status -> publishPending()))) continue;
            } catch (RuntimeException e) {
                log.error("No se pudo revisar la outbox, se reintenta: {}", e.toString());
            }
            try {
                signal.tryAcquire(POLL_SECONDS, TimeUnit.SECONDS);
                signal.drainPermits();
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private int publishPending() {
        if (!db.sql("SELECT pg_try_advisory_xact_lock(?)").param(LOCK_KEY).query(Boolean.class).single()) return 0;
        List<Row> rows = db.sql("""
                SELECT id, topic, payload::text AS payload FROM payment_outbox
                WHERE published_at IS NULL ORDER BY id LIMIT ?
                """).param(BATCH).query(Row.class).list();
        int sent = 0;
        for (Row row : rows) {
            try {
                kafka.send(row.topic(), row.payload()).get(15, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return sent;
            } catch (Exception e) {
                log.error("No se pudo publicar en Kafka, se reintenta: {}", e.toString());
                return sent; // lo ya enviado se confirma; el resto espera
            }
            db.sql("UPDATE payment_outbox SET published_at = now() WHERE id = ?").param(row.id()).update();
            log.info("Evento publicado | topic={} | id={}", row.topic(), row.id());
            sent++;
        }
        return sent;
    }
}
