package co.cinemaplus.payments.consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import co.cinemaplus.payments.model.payment.gateways.PaymentEvents;
import co.cinemaplus.payments.usecase.startcheckout.StartCheckoutUseCase;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PaymentInitiatedListenerTest {
    private static final String TOPIC = "payment.initiated";
    private static final String CONTEXT = """
            {"order_id": 7, "user_id": 3, "user_email": "a@cinemaplus.co", "customer_name": "Ana", "movie_id": 1,
             "movie_title": "Dune", "quantity": 2, "total_amount": 40000, "purchase_created_at": "2026-12-05T10:00:00Z"}
            """;

    private final StartCheckoutUseCase startCheckout = mock(StartCheckoutUseCase.class);
    private final PaymentEvents events = mock(PaymentEvents.class);
    private final PaymentInitiatedListener listener =
            new PaymentInitiatedListener(startCheckout, events, new EventContracts(JsonMapper.builder().build()));

    @Test
    void validEvent_shouldStartTheCheckout() {
        listener.on(record(initiated("wompi", "40000", CONTEXT)));

        verify(startCheckout).start(any());
        verifyNoInteractions(events);
    }

    @Test
    void unsupportedFlow_shouldBeRejectedSoBookingCancelsRightAway() {
        listener.on(record(initiated("card", "40000", CONTEXT)));

        verify(events).rejected(contains("\"order_id\":7"), anyString());
        verify(events, never()).discarded(anyString(), anyString(), anyString());
        verifyNoInteractions(startCheckout);
    }

    @Test
    void eventThatBreaksItsSchema_shouldBeSetAsideWithoutCharging() {
        final String zero = initiated("wompi", "0", CONTEXT);

        listener.on(record(zero));

        verify(events).discarded(eq(TOPIC), eq(zero), contains("amount"));
        verifyNoInteractions(startCheckout);
    }

    @Test
    void messageThatIsNotJson_shouldBeSetAside() {
        listener.on(record("no es json"));

        verify(events).discarded(eq(TOPIC), eq("no es json"), contains("JSON"));
        verifyNoInteractions(startCheckout);
    }

    private static String initiated(String flow, String amount, String context) {
        return "{\"flow\": \"%s\", \"amount\": %s, \"expires_at\": \"2026-12-05T10:10:00Z\", \"order_context\": %s}"
                .formatted(flow, amount, context);
    }

    private static ConsumerRecord<String, String> record(String value) {
        return new ConsumerRecord<>(TOPIC, 0, 0L, "7", value);
    }
}
