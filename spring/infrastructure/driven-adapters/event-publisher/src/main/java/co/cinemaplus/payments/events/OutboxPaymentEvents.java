package co.cinemaplus.payments.events;

import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.gateways.PaymentEvents;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Traduce los avisos del dominio a los eventos que esperan los demás servicios. */
@Component
public class OutboxPaymentEvents implements PaymentEvents {
    private static final String SUCCESS = "payment.success";
    private static final String FAILED = "payment.failed";
    private static final List<String> FAILED_FIELDS =
            List.of("order_id", "user_id", "user_email", "movie_id", "quantity", "total_amount");
    private static final Map<PaymentStatus, String> FAILURE_REASONS = Map.of(
            PaymentStatus.DECLINED, "Wompi rechazó el pago.",
            PaymentStatus.VOIDED, "El pago fue anulado.",
            PaymentStatus.ERROR, "El pago no se pudo completar en Wompi.");

    private final Outbox outbox;
    private final JsonMapper json;

    public OutboxPaymentEvents(Outbox outbox, JsonMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    @Override
    public void settled(Payment payment) {
        if (payment.status() == PaymentStatus.APPROVED) {
            outbox.add(SUCCESS, success(payment));
        } else {
            final ObjectNode event = failed(payment.order().context(), FAILURE_REASONS.get(payment.status()));
            event.put("transaction_id", payment.transaction().id());
            event.put("payment_reference", payment.reference());
            outbox.add(FAILED, event);
        }
    }

    @Override
    public void rejected(String orderContext, String reason) {
        outbox.add(FAILED, failed(orderContext, reason).putNull("transaction_id"));
    }

    @Override
    public void discarded(String topic, String message, String error) {
        final ObjectNode event = json.createObjectNode().put("original_topic", topic).put("error", error)
                .put("failed_at", OffsetDateTime.now().toString());
        outbox.add(topic + ".dlq", event.set("original_payload", readable(message)));
    }

    private ObjectNode success(Payment payment) {
        final String lastFour = payment.transaction().lastFour();
        return ((ObjectNode) json.readTree(payment.order().context()))
                .put("transaction_id", payment.transaction().id())
                .put("payment_reference", payment.reference())
                .put("payment_method_type", payment.transaction().methodType())
                .put("payment_last_four", lastFour == null ? "****" : lastFour);
    }

    private ObjectNode failed(String orderContext, String reason) {
        final JsonNode context = json.readTree(orderContext);
        final ObjectNode event = json.createObjectNode();
        FAILED_FIELDS.forEach(field -> event.set(field, context.get(field)));
        return event.put("failure_reason", reason);
    }

    private JsonNode readable(String message) {
        try {
            return json.readTree(message);
        } catch (JacksonException notJson) {
            return json.valueToTree(message);
        }
    }
}
