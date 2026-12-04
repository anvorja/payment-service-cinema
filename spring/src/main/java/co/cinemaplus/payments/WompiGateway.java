package co.cinemaplus.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.springframework.stereotype.Component;

/** Wompi (https://docs.wompi.co): Web Checkout, consulta, anulación y eventos firmados. */
@Component
public class WompiGateway {
    /** Wompi no respondió o respondió algo inesperado. */
    static class Unavailable extends RuntimeException {
        Unavailable(String message) { super(message); }
    }

    record VoidResult(boolean ok, String reason) {}

    /** valid: la firma es correcta. outcome: solo en transaction.updated. */
    record Event(boolean valid, Optional<Outcome> outcome) {
        static final Event INVALID = new Event(false, Optional.empty());
    }

    private static final DateTimeFormatter WOMPI_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'");
    private static final Map<String, String> STATUSES = Map.of("APPROVED", "approved", "DECLINED", "declined",
            "VOIDED", "voided", "ERROR", "error", "PENDING", "pending");

    private final Settings settings;
    private final Settings.Wompi wompi;
    private final ObjectMapper json;
    private final HttpClient http;

    WompiGateway(Settings settings, ObjectMapper json) {
        this.settings = settings;
        this.wompi = settings.wompi();
        this.json = json;
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout()).build();
    }

    /** Enlace del Web Checkout. Pasada la expiración, que va firmada, Wompi no lo cobra. */
    String checkoutUrl(Payment p) {
        String expiration = p.expiresAt().withOffsetSameInstant(ZoneOffset.UTC).format(WOMPI_TIME);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("public-key", wompi.publicKey());
        params.put("currency", p.currency());
        params.put("amount-in-cents", String.valueOf(p.amountInCents()));
        params.put("reference", p.reference());
        params.put("signature:integrity",
                sha256(p.reference() + p.amountInCents() + p.currency() + expiration + wompi.integritySecret()));
        params.put("expiration-time", expiration);
        params.put("redirect-url", settings.redirectUrl());
        params.put("customer-data:email", p.userEmail());
        return wompi.checkoutUrl() + "?" + params.entrySet().stream()
                .map(e -> encode(e.getKey()) + "=" + encode(e.getValue())).collect(Collectors.joining("&"));
    }

    /** Consulta una transacción. Vacío si Wompi no la conoce. */
    Optional<Outcome> fetchTransaction(String transactionId) {
        return data("/transactions/" + encode(transactionId)).map(this::toOutcome);
    }

    /** La transacción más reciente de una referencia, por si no llegó el evento ni volvió la persona. */
    Optional<Outcome> findByReference(String reference) {
        return data("/transactions?reference=" + encode(reference)).flatMap(data -> data.isArray()
                ? StreamSupport.stream(data.spliterator(), false)
                        .max(Comparator.comparing(t -> t.path("created_at").asText(""))).map(this::toOutcome)
                : Optional.of(toOutcome(data)));
    }

    /** Anula una transacción con tarjeta. Un rechazo de Wompi no es una excepción. */
    VoidResult voidTransaction(String transactionId) {
        HttpResponse<String> res = send("POST", "/transactions/" + encode(transactionId) + "/void");
        if (res.statusCode() / 100 == 2) return new VoidResult(true, null);
        String reason = "sin detalle";
        try {
            JsonNode error = json.readTree(res.body()).path("error");
            for (String field : new String[] {"reason", "messages", "type"}) {
                if (error.hasNonNull(field)) {
                    reason = error.get(field).isValueNode() ? error.get(field).asText() : error.get(field).toString();
                    break;
                }
            }
        } catch (IOException ignored) {
            // Wompi no devolvió JSON: basta con el código.
        }
        return new VoidResult(false, "Wompi respondió " + res.statusCode() + ": " + reason);
    }

    /** Firma: SHA256 de los valores de signature.properties en orden, más el timestamp y el secreto de eventos. */
    Event verifyEvent(JsonNode event) {
        JsonNode properties = event.path("signature").path("properties");
        JsonNode checksum = event.path("signature").path("checksum");
        JsonNode timestamp = event.path("timestamp");
        JsonNode data = event.path("data");
        if (!properties.isArray() || !checksum.isTextual() || !(timestamp.isNumber() || timestamp.isTextual())) {
            return Event.INVALID;
        }
        StringBuilder raw = new StringBuilder();
        for (JsonNode path : properties) {
            JsonNode node = data;
            for (String key : path.asText().split("\\.")) node = node.path(key);
            raw.append(node.isNull() ? "" : node.asText(""));
        }
        String expected = sha256(raw + timestamp.asText() + wompi.eventsSecret());
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                checksum.asText().toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            return Event.INVALID;
        }
        JsonNode transaction = data.path("transaction");
        boolean updated = "transaction.updated".equals(event.path("event").asText()) && transaction.isObject();
        return new Event(true, updated ? Optional.of(toOutcome(transaction)) : Optional.empty());
    }

    private Optional<JsonNode> data(String path) {
        HttpResponse<String> res = send("GET", path);
        if (res.statusCode() == 404) return Optional.empty();
        if (res.statusCode() >= 400) throw new Unavailable("Wompi respondió " + res.statusCode());
        try {
            return Optional.of(json.readTree(res.body()).path("data")).filter(d -> !d.isMissingNode() && !d.isNull());
        } catch (IOException e) {
            throw new Unavailable("Wompi devolvió algo que no es JSON");
        }
    }

    private HttpResponse<String> send(String method, String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(wompi.apiUrl().replaceAll("/+$", "") + path))
                .header("Authorization", "Bearer " + wompi.privateKey()).timeout(timeout())
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new Unavailable("Wompi no responde: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Consulta a Wompi interrumpida");
        }
    }

    private Outcome toOutcome(JsonNode t) {
        JsonNode lastFour = t.path("payment_method").path("extra").path("last_four");
        return new Outcome(t.required("reference").asText(), t.required("id").asText(),
                STATUSES.getOrDefault(t.path("status").asText(), "error"), t.required("amount_in_cents").asInt(),
                t.required("currency").asText(), t.path("payment_method_type").asText(null), lastFour.asText(null));
    }

    private Duration timeout() {
        return Duration.ofMillis((long) (wompi.timeoutSeconds() * 1000));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
