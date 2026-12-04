package co.cinemaplus.payments.wompi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import co.cinemaplus.payments.model.exceptions.InvalidNotificationException;
import co.cinemaplus.payments.model.payment.Buyer;
import co.cinemaplus.payments.model.payment.Charge;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class WompiGatewayTest {
    private static final String TRANSACTION = """
            {"id":"tx-%s","reference":"ref","status":"%s","amount_in_cents":100,"currency":"COP",
             "payment_method_type":"CARD","payment_method":{"extra":{"last_four":"4242"}},"created_at":"2026-12-0%s"}""";

    private HttpServer server;
    private WompiGateway gateway;
    private int status = 200;
    private String response = "{}";

    @BeforeEach
    void startWompi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            final byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        final WompiSettings settings = new WompiSettings("pub", "prv", "integrity", "events",
                "http://localhost:" + server.getAddress().getPort(), "https://checkout/", "http://app/r", 2);
        final JsonMapper json = new JsonMapper();
        gateway = new WompiGateway(settings, new WompiClient(settings, json), json);
    }

    @AfterEach
    void stopWompi() {
        server.stop(0);
    }

    private static String notification(String checksum) {
        return """
                {"event":"transaction.updated","timestamp":1,"data":{"transaction":%s},
                 "signature":{"properties":["transaction.id","transaction.status"],"checksum":"%s"}}"""
                .formatted(TRANSACTION.formatted(1, "APPROVED", 1), checksum);
    }

    @Test
    void whenBuildingTheLink_shouldSignItsExpiration() {
        final Payment payment = new Payment(null, "ref", null, new Buyer(1, "ana@example.com"),
                new Charge("", 100, "COP", OffsetDateTime.parse("2026-12-03T07:00:00-05:00")), null,
                PaymentStatus.PENDING, null, null, null);

        assertThat(gateway.checkoutUrl(payment)).startsWith("https://checkout/?public-key=pub")
                .contains("expiration-time=2026-12-03T12%3A00%3A00.000Z", "customer-data%3Aemail=ana%40example.com",
                        "signature%3Aintegrity=" + Signature.of("ref100COP2026-12-03T12:00:00.000Zintegrity"));
    }

    @Test
    void whenThereAreSeveralTransactions_shouldTakeTheLatest() {
        response = "{\"data\":[%s,%s]}".formatted(TRANSACTION.formatted(1, "DECLINED", 1), TRANSACTION.formatted(2, "APPROVED", 2));

        assertThat(gateway.findLatestTransaction("ref")).get().satisfies(found -> {
            assertThat(found.status()).isEqualTo(PaymentStatus.APPROVED);
            assertThat(found.transaction().lastFour()).isEqualTo("4242");
        });
    }

    @Test
    void whenWompiDoesNotKnowIt_shouldBeEmpty() {
        status = 404;

        assertThat(gateway.findTransaction("tx")).isEmpty();
    }

    @Test
    void whenWompiFails_shouldBeUnavailable() {
        status = 500;
        assertThatThrownBy(() -> gateway.findTransaction("tx")).isInstanceOf(GatewayUnavailableException.class);

        server.stop(0);
        assertThatThrownBy(() -> gateway.findTransaction("tx")).isInstanceOf(GatewayUnavailableException.class);
    }

    @Test
    void whenWompiRefusesToVoid_shouldExplainWhy() {
        assertThat(gateway.voidTransaction("tx")).isEmpty();

        status = 422;
        response = "{\"error\":{\"reason\":\"muy tarde\"}}";
        assertThat(gateway.voidTransaction("tx")).get().asString().contains("422", "muy tarde");

        status = 503;
        assertThatThrownBy(() -> gateway.voidTransaction("tx")).isInstanceOf(GatewayUnavailableException.class);
    }

    @Test
    void whenTheSignatureMatches_shouldReadTheResult() {
        final String checksum = Signature.of("tx-1" + "APPROVED" + "1" + "events");

        assertThat(gateway.readNotification(notification(checksum))).isPresent();
    }

    @Test
    void whenTheSignatureIsWrong_shouldRejectIt() {
        assertThatThrownBy(() -> gateway.readNotification(notification("falsa"))).isInstanceOf(InvalidNotificationException.class);
        assertThatThrownBy(() -> gateway.readNotification("{}")).isInstanceOf(InvalidNotificationException.class);
        assertThatThrownBy(() -> gateway.readNotification("no json")).isInstanceOf(InvalidNotificationException.class);
    }
}
