package co.cinemaplus.payments.wompi;

import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Llamadas HTTP a Wompi, con la llave privada. */
@Component
public class WompiClient {
    private static final Logger log = LoggerFactory.getLogger(WompiClient.class);
    private static final int NOT_FOUND = 404;
    private static final int FIRST_ERROR = 400;
    private static final int FIRST_SERVER_ERROR = 500;

    private final WompiSettings settings;
    private final JsonMapper json;
    private final HttpClient http;

    public WompiClient(WompiSettings settings, JsonMapper json) {
        this.settings = settings;
        this.json = json;
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(settings.timeout()).build();
    }

    Optional<JsonNode> get(String path) {
        final HttpResponse<String> response = send("GET", path);
        if (response.statusCode() == NOT_FOUND) {
            return Optional.empty();
        }
        if (response.statusCode() >= FIRST_ERROR) {
            throw unavailable("respondió " + response.statusCode());
        }
        return body(response).map(body -> body.path("data")).filter(data -> !data.isMissingNode() && !data.isNull());
    }

    /** Vacío si Wompi aceptó; si no, el motivo. */
    Optional<String> post(String path) {
        final HttpResponse<String> response = send("POST", path);
        if (response.statusCode() < FIRST_ERROR) {
            return Optional.empty();
        }
        if (response.statusCode() >= FIRST_SERVER_ERROR) {
            // Fallo pasajero: se puede reintentar. Solo un rechazo obliga a devolver a mano.
            throw unavailable("respondió " + response.statusCode());
        }
        final String reason = body(response).map(body -> body.path("error")).map(WompiClient::reason).orElse("sin detalle");
        return Optional.of("Wompi respondió %d: %s".formatted(response.statusCode(), reason));
    }

    private static String reason(JsonNode error) {
        return error.hasNonNull("reason") ? error.get("reason").toString() : error.path("messages").toString();
    }

    private Optional<JsonNode> body(HttpResponse<String> response) {
        try {
            return Optional.ofNullable(json.readTree(response.body()));
        } catch (JacksonException notJson) {
            return Optional.empty();
        }
    }

    private HttpResponse<String> send(String method, String path) {
        final HttpRequest request = HttpRequest.newBuilder(URI.create(settings.apiUrl().replaceAll("/+$", "") + path))
                .header("Authorization", "Bearer " + settings.privateKey()).timeout(settings.timeout())
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw unavailable("no responde: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("consulta interrumpida");
        }
    }

    private static GatewayUnavailableException unavailable(String detail) {
        log.warn("Wompi {}", detail);
        return new GatewayUnavailableException();
    }
}
