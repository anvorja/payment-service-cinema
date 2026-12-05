package co.cinemaplus.payments.consumer;

import co.cinemaplus.payments.model.payment.Buyer;
import co.cinemaplus.payments.model.payment.CheckoutOrder;
import co.cinemaplus.payments.model.payment.Order;
import co.cinemaplus.payments.model.payment.gateways.PaymentEvents;
import co.cinemaplus.payments.usecase.startcheckout.StartCheckoutUseCase;
import java.time.OffsetDateTime;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** booking ya reservó el cupo y pide cobrar la compra. */
@Component
public class PaymentInitiatedListener {
    static final String ID = "payment-initiated";
    private static final Logger log = LoggerFactory.getLogger(PaymentInitiatedListener.class);
    private static final String SUPPORTED_FLOW = "wompi";

    private final StartCheckoutUseCase startCheckout;
    private final PaymentEvents events;
    private final EventContracts contracts;

    public PaymentInitiatedListener(StartCheckoutUseCase startCheckout, PaymentEvents events, EventContracts contracts) {
        this.startCheckout = startCheckout;
        this.events = events;
        this.contracts = contracts;
    }

    /** Un mensaje que no cumple su schema o no se puede procesar se aparta. Si tampoco se puede guardar, se vuelve a leer. */
    @KafkaListener(id = ID, idIsGroup = false, topics = "payment.initiated", autoStartup = "false")
    public void on(ConsumerRecord<String, String> message) {
        try {
            handle(message.topic(), contracts.read(message.topic(), message.value()));
        } catch (RuntimeException e) {
            log.error("Mensaje apartado | topic={} | {}", message.topic(), e.toString());
            events.discarded(message.topic(), message.value(), e.toString());
        }
    }

    /** Un flujo que no se soporta se rechaza con payment.failed, para que booking cancele ya: no va a la cola de errores. */
    private void handle(String topic, JsonNode event) {
        final JsonNode context = event.path("order_context");
        if (SUPPORTED_FLOW.equals(event.path("flow").asString(""))) {
            startCheckout.start(toCheckout(contracts.check(topic, event), context));
        } else {
            log.error("Flujo de pago no soportado | order_id={}", context.path("order_id"));
            events.rejected(context.toString(), "Medio de pago no soportado. Intenta de nuevo.");
        }
    }

    private static CheckoutOrder toCheckout(JsonNode event, JsonNode context) {
        final Integer userId = context.hasNonNull("user_id") ? context.get("user_id").asInt() : null;
        return new CheckoutOrder(new Order(context.required("order_id").asInt(), context.toString()),
                new Buyer(userId, context.required("user_email").asString()), context.path("movie_title").asString("Cine"),
                context.path("quantity").asInt(1), event.required("amount").asDecimal(),
                OffsetDateTime.parse(event.required("expires_at").asString()));
    }
}
