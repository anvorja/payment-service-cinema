package co.cinemaplus.payments.wompi;

import co.cinemaplus.payments.model.exceptions.InvalidNotificationException;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.Transaction;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Wompi (https://docs.wompi.co): Web Checkout, consulta, anulación y avisos firmados. */
@Component
public class WompiGateway implements PaymentGateway {
    private static final DateTimeFormatter WOMPI_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'");
    private static final Map<String, PaymentStatus> STATUSES = Map.of("APPROVED", PaymentStatus.APPROVED,
            "DECLINED", PaymentStatus.DECLINED, "VOIDED", PaymentStatus.VOIDED, "PENDING", PaymentStatus.PENDING);

    private final WompiSettings settings;
    private final WompiClient client;
    private final JsonMapper json;

    public WompiGateway(WompiSettings settings, WompiClient client, JsonMapper json) {
        this.settings = settings;
        this.client = client;
        this.json = json;
    }

    /** La fecha de vencimiento va firmada: después de ella, Wompi no cobra el enlace. */
    @Override
    public String checkoutUrl(Payment payment) {
        final String amount = String.valueOf(payment.charge().amountInCents());
        final String currency = payment.charge().currency();
        final String expiration = payment.charge().expiresAt().withOffsetSameInstant(ZoneOffset.UTC).format(WOMPI_TIME);
        final Map<String, String> params = new LinkedHashMap<>();
        params.put("public-key", settings.publicKey());
        params.put("currency", currency);
        params.put("amount-in-cents", amount);
        params.put("reference", payment.reference());
        params.put("signature:integrity",
                Signature.of(payment.reference() + amount + currency + expiration + settings.integritySecret()));
        params.put("expiration-time", expiration);
        params.put("redirect-url", settings.redirectUrl());
        params.put("customer-data:email", payment.buyer().email());
        return settings.checkoutUrl() + "?" + params.entrySet().stream()
                .map(param -> encode(param.getKey()) + "=" + encode(param.getValue())).collect(Collectors.joining("&"));
    }

    @Override
    public Optional<TransactionOutcome> findTransaction(String transactionId) {
        return client.get("/transactions/" + encode(transactionId)).map(WompiGateway::toOutcome);
    }

    @Override
    public Optional<TransactionOutcome> findLatestTransaction(String reference) {
        return client.get("/transactions?reference=" + encode(reference))
                .flatMap(found -> StreamSupport.stream(found.spliterator(), false)
                        .max(Comparator.comparing(transaction -> transaction.path("created_at").asString(""))))
                .map(WompiGateway::toOutcome);
    }

    @Override
    public Optional<String> voidTransaction(String transactionId) {
        return client.post("/transactions/" + encode(transactionId) + "/void");
    }

    @Override
    public Optional<TransactionOutcome> readNotification(String body) {
        final JsonNode event = parse(body);
        if (!isSigned(event)) {
            throw new InvalidNotificationException();
        }
        return Optional.of(event).filter(e -> "transaction.updated".equals(e.path("event").asString("")))
                .map(e -> e.path("data").path("transaction")).filter(JsonNode::isObject).map(WompiGateway::toOutcome);
    }

    private JsonNode parse(String body) {
        try {
            return json.readTree(body);
        } catch (JacksonException notJson) {
            throw new InvalidNotificationException();
        }
    }

    /** SHA256 de los valores que lista el aviso, en orden, más su hora y el secreto de eventos. */
    private boolean isSigned(JsonNode event) {
        final StringBuilder signed = new StringBuilder();
        for (JsonNode path : event.path("signature").path("properties")) {
            signed.append(text(event.path("data").at("/" + path.asString("").replace('.', '/'))));
        }
        signed.append(text(event.path("timestamp"))).append(settings.eventsSecret());
        return Signature.matches(signed.toString(), event.path("signature").path("checksum").asString(""));
    }

    private static String text(JsonNode value) {
        return value.isNull() ? "" : value.asString("");
    }

    private static TransactionOutcome toOutcome(JsonNode found) {
        final Transaction transaction = new Transaction(found.required("id").asString(),
                found.path("payment_method_type").asString(null),
                found.path("payment_method").path("extra").path("last_four").asString(null));
        return new TransactionOutcome(found.required("reference").asString(),
                STATUSES.getOrDefault(found.path("status").asString(""), PaymentStatus.ERROR),
                found.required("amount_in_cents").asInt(), found.required("currency").asString(), transaction);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
