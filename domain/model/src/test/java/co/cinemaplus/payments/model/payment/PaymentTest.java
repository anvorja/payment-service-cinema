package co.cinemaplus.payments.model.payment;

import static org.assertj.core.api.Assertions.assertThat;

import co.cinemaplus.payments.model.exceptions.DomainException;
import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import co.cinemaplus.payments.model.exceptions.InvalidNotificationException;
import co.cinemaplus.payments.model.exceptions.InvalidRechargeException;
import co.cinemaplus.payments.model.exceptions.PaymentNotFoundException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PaymentTest {
    private static final OffsetDateTime EXPIRES = OffsetDateTime.parse("2026-12-03T12:00:00Z");
    private static final Transaction CARD = new Transaction("tx", "CARD", "4242");

    private static Payment payment(PaymentKind kind, PaymentStatus status, Transaction transaction) {
        return new Payment(UUID.randomUUID(), "ref", kind, new Buyer(1, "ana@example.com"),
                new Charge("1 boleta", 2_000_000, "COP", EXPIRES), new Order(1, "{}"), status, transaction, null, EXPIRES);
    }

    private static Payment pending() {
        return payment(PaymentKind.TICKETS, PaymentStatus.PENDING, null);
    }

    private static TransactionOutcome outcome(int cents, String currency) {
        return new TransactionOutcome("ref", PaymentStatus.APPROVED, cents, currency, CARD);
    }

    @Test
    void whenTheAmountMatches_shouldTakeTheResult() {
        assertThat(pending().apply(outcome(2_000_000, "COP"))).get()
                .returns(PaymentStatus.APPROVED, Payment::status).returns(CARD, Payment::transaction);
    }

    @Test
    void whenTheAmountOrCurrencyDiffer_shouldBeAnError() {
        assertThat(pending().apply(outcome(100, "COP"))).get().returns(PaymentStatus.ERROR, Payment::status);
        assertThat(pending().apply(outcome(2_000_000, "USD"))).get().returns(PaymentStatus.ERROR, Payment::status);
    }

    @Test
    void whenItIsFinal_shouldNeverChange() {
        assertThat(payment(PaymentKind.TICKETS, PaymentStatus.DECLINED, CARD).apply(outcome(2_000_000, "COP"))).isEmpty();
    }

    @Test
    void whenNobodyPaidInTime_shouldExpire() {
        assertThat(pending().isExpired(EXPIRES)).isTrue();
        assertThat(pending().isPayable(EXPIRES)).isFalse();
        assertThat(pending().isPayable(EXPIRES.minusSeconds(1))).isTrue();
        assertThat(pending().isExpired(EXPIRES.minusSeconds(1))).isFalse();
    }

    @Test
    void whenATransactionStarted_shouldNotExpireNorBePaidAgain() {
        final Payment started = payment(PaymentKind.TICKETS, PaymentStatus.PENDING, CARD);

        assertThat(started.isExpired(EXPIRES)).isFalse();
        assertThat(started.isPayable(EXPIRES.minusDays(1))).isFalse();
        assertThat(payment(PaymentKind.TICKETS, PaymentStatus.APPROVED, null).isExpired(EXPIRES)).isFalse();
    }

    @Test
    void whenRefunded_shouldBeVoidedOnlyIfTheGatewayDidIt() {
        final Payment paid = payment(PaymentKind.TICKETS, PaymentStatus.APPROVED, CARD);

        assertThat(paid.refunded(new Refund(Refund.Status.VOIDED, "")).status()).isEqualTo(PaymentStatus.VOIDED);
        assertThat(paid.refunded(new Refund(Refund.Status.MANUAL_REQUIRED, "")).status()).isEqualTo(PaymentStatus.APPROVED);
    }

    @Test
    void whenDescribingAPayment_shouldKnowItsOwnerAndKind() {
        assertThat(pending().isOwnedBy("ana@example.com")).isTrue();
        assertThat(pending().isOwnedBy("otra@example.com")).isFalse();
        assertThat(pending().isForTickets()).isTrue();
        assertThat(payment(PaymentKind.RECHARGE, PaymentStatus.PENDING, null).isForTickets()).isFalse();
        assertThat(CARD.isCard()).isTrue();
        assertThat(new Transaction("tx", "NEQUI", null).isCard()).isFalse();
    }

    @Test
    void whenAnErrorIsRaised_shouldCarryAStableCode() {
        assertThat(Stream.of(new PaymentNotFoundException(), new InvalidNotificationException(),
                new GatewayUnavailableException(), new InvalidRechargeException(1, 2)).map(DomainException::getCode))
                .containsExactly("PAYMENT_NOT_FOUND", "INVALID_NOTIFICATION", "GATEWAY_UNAVAILABLE", "INVALID_RECHARGE");
    }

    @Test
    void whenBuildingValues_shouldKeepTheirData() {
        assertThat(new PaymentPolicy("p", "COP", 1, 2, Duration.ZERO, Duration.ZERO).currency()).isEqualTo("COP");
        assertThat(new CheckoutOrder(new Order(1, "{}"), new Buyer(1, "a"), "t", 1, BigDecimal.ONE, EXPIRES).quantity())
                .isEqualTo(1);
    }
}
