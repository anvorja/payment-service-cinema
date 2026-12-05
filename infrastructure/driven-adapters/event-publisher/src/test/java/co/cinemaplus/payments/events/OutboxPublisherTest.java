package co.cinemaplus.payments.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import co.cinemaplus.payments.events.Outbox.OutboxEvent;
import co.cinemaplus.payments.kafka.KafkaConnection;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxPublisherTest {
    private static final int STARTS = 3_000;

    @Test
    void whenStarted_shouldAlwaysKeepPublishing() throws InterruptedException {
        final Semaphore polled = new Semaphore(0);
        final TransactionTemplate transaction = mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call -> {
            polled.release();
            return 0;
        });
        final Outbox outbox = mock(Outbox.class);
        doAnswer(call -> {
            Thread.sleep(call.<Long>getArgument(0) * 1_000);
            return null;
        }).when(outbox).await(anyLong());
        final KafkaConnection connection = new KafkaConnection("kafka:9092", "PLAINTEXT", "", "", "group");

        for (int start = 1; start <= STARTS; start++) {
            polled.drainPermits();
            final OutboxPublisher publisher = new OutboxPublisher(outbox, null, transaction, connection);
            publisher.start();
            assertThat(polled.tryAcquire(2, TimeUnit.SECONDS)).as("arranque %d", start).isTrue();
            publisher.stop();
        }
    }

    @Test
    void paymentResults_shouldUseTheirOrderAsKey() {
        assertThat(OutboxPublisher.keyOf("{\"order_id\": 7, \"transaction_id\": \"tx\"}")).isEqualTo("7");
        assertThat(OutboxPublisher.keyOf("{\"original_topic\": \"payment.initiated\", \"error\": \"roto\"}")).isNull();
    }

    @Test
    void eventWithATrace_shouldCarryItAsHeaders() {
        final String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        final ProducerRecord<String, String> record = OutboxPublisher.record(new OutboxEvent(1, "payment.success",
                "{\"order_id\": 7}", "{\"traceparent\": \"" + traceparent + "\"}"));

        final Header header = record.headers().lastHeader("traceparent");
        assertThat(new String(header.value(), StandardCharsets.UTF_8)).isEqualTo(traceparent);
        assertThat(record.key()).isEqualTo("7");
        assertThat(record.topic()).isEqualTo("payment.success");
    }

    @Test
    void eventWithoutATrace_shouldGoWithoutHeaders() {
        final ProducerRecord<String, String> record = OutboxPublisher.record(new OutboxEvent(1, "payment.success",
                "{\"order_id\": 7}", null));

        assertThat(record.headers().toArray()).isEmpty();
    }
}
