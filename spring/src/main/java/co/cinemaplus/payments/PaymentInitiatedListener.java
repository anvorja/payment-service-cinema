package co.cinemaplus.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** booking ya reservó el cupo y pide cobrar: crea el cobro que la persona paga en Wompi. */
@Component
public class PaymentInitiatedListener {
    static final String ID = "payment-initiated";
    private static final Logger log = LoggerFactory.getLogger(PaymentInitiatedListener.class);

    private final PaymentService service;
    private final Outbox outbox;
    private final ObjectMapper json;

    PaymentInitiatedListener(PaymentService service, Outbox outbox, ObjectMapper json) {
        this.service = service;
        this.outbox = outbox;
        this.json = json;
    }

    @KafkaListener(id = ID, idIsGroup = false, topics = "payment.initiated", autoStartup = "false")
    void on(ConsumerRecord<String, String> record) {
        try {
            handle(json.readTree(String.valueOf(record.value())));
        } catch (Exception e) {
            // Si tampoco se puede guardar (base caída), add lanza y el mensaje se vuelve a leer.
            log.error("Mensaje apartado en la cola de errores | topic={} | {}", record.topic(), e.toString());
            outbox.add(record.topic() + ".dlq", deadLetter(record, e));
            outbox.wake();
        }
    }

    private void handle(JsonNode event) {
        JsonNode context = event.path("order_context");
        if (!"wompi".equals(event.path("flow").asText())) {
            log.error("payment.initiated con flujo no soportado | order_id={}", context.path("order_id"));
            service.rejectFlow(context);
            return;
        }
        service.startTicketCheckout(context, event.required("amount").asDouble(),
                OffsetDateTime.parse(event.required("expires_at").asText()));
    }

    private ObjectNode deadLetter(ConsumerRecord<String, String> record, Exception error) {
        JsonNode original;
        try {
            original = json.readTree(record.value());
        } catch (IOException | IllegalArgumentException e) {
            original = json.valueToTree(record.value());
        }
        ObjectNode node = json.valueToTree(Map.of("original_topic", record.topic(), "error", error.toString(),
                "failed_at", OffsetDateTime.now().toString()));
        return node.set("original_payload", original);
    }
}
