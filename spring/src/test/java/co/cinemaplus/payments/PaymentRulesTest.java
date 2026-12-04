package co.cinemaplus.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class PaymentRulesTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-03T12:00:00Z");

    private static Payment payment(String status, String transactionId) {
        return new Payment(null, "ref", "tickets", 1, 1, "a@b.co", "", 2_000_000, "COP", status, transactionId, null,
                null, NOW, null, null, null, NOW);
    }

    private static Outcome outcome(String status, int cents) {
        return new Outcome("ref", "tx", status, cents, "COP", "CARD", "4242");
    }

    @Test
    void elPagoPendienteTomaElResultado() {
        assertThat(PaymentRules.settledStatus(payment("pending", null), outcome("approved", 2_000_000))).contains("approved");
    }

    @Test
    void elPagoFinalNuncaCambia() {
        assertThat(PaymentRules.settledStatus(payment("approved", "tx"), outcome("declined", 2_000_000))).isEmpty();
    }

    @Test
    void otroMontoEsError() {
        assertThat(PaymentRules.settledStatus(payment("pending", null), outcome("approved", 100))).contains("error");
    }

    @Test
    void venceSoloSiNoEmpezoNingunaTransaccion() {
        assertThat(PaymentRules.viewStatus(payment("pending", null), NOW)).isEqualTo("expired");
        assertThat(PaymentRules.viewStatus(payment("pending", "tx"), NOW)).isEqualTo("pending");
    }

    @Test
    void pesosACentavos() {
        assertThat(PaymentRules.toCents(194800.0)).isEqualTo(19_480_000);
        assertThat(PaymentRules.toCents(0.29)).isEqualTo(29);
    }
}
