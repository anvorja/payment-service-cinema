package co.cinemaplus.payments.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import co.cinemaplus.payments.model.exceptions.GatewayUnavailableException;
import co.cinemaplus.payments.model.exceptions.InvalidRechargeException;
import co.cinemaplus.payments.model.exceptions.PaymentNotFoundException;
import co.cinemaplus.payments.model.payment.Buyer;
import co.cinemaplus.payments.model.payment.CheckoutOrder;
import co.cinemaplus.payments.model.payment.Order;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentPolicy;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.Refund;
import co.cinemaplus.payments.model.payment.Transaction;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import co.cinemaplus.payments.usecase.createrecharge.CreateRechargeUseCase;
import co.cinemaplus.payments.usecase.findpayments.FindPaymentsUseCase;
import co.cinemaplus.payments.usecase.receivenotification.ReceiveNotificationUseCase;
import co.cinemaplus.payments.usecase.reconcilepayments.ReconcilePaymentsUseCase;
import co.cinemaplus.payments.usecase.refundpayment.RefundPaymentUseCase;
import co.cinemaplus.payments.usecase.settlepayment.SettlePaymentUseCase;
import co.cinemaplus.payments.usecase.startcheckout.StartCheckoutUseCase;
import co.cinemaplus.payments.usecase.verifypayment.VerifyPaymentUseCase;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class UseCasesTest {
    private static final String ANA = "ana@example.com";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);
    private static final OffsetDateTime NOW = OffsetDateTime.now(CLOCK);
    private static final PaymentPolicy POLICY =
            new PaymentPolicy("cinemaplus", "COP", 10_000, 1_000_000, Duration.ofMinutes(30), Duration.ofMinutes(30));

    private final Fakes fakes = new Fakes();
    private final StartCheckoutUseCase startCheckout = new StartCheckoutUseCase(fakes, POLICY, CLOCK);
    private final SettlePaymentUseCase settle = new SettlePaymentUseCase(fakes, fakes, fakes);
    private final RefundPaymentUseCase refund = new RefundPaymentUseCase(fakes, fakes, fakes);
    private final VerifyPaymentUseCase verify = new VerifyPaymentUseCase(fakes, fakes, settle);
    private final CreateRechargeUseCase recharge = new CreateRechargeUseCase(fakes, POLICY, CLOCK);
    private final FindPaymentsUseCase find = new FindPaymentsUseCase(fakes, fakes, CLOCK);
    private final ReconcilePaymentsUseCase reconcile = new ReconcilePaymentsUseCase(fakes, fakes, settle, POLICY, CLOCK);

    private boolean checkout(int orderId, int quantity, String title) {
        return startCheckout.start(new CheckoutOrder(new Order(orderId, "{}"), new Buyer(7, ANA), title, quantity,
                new BigDecimal("20000.0"), NOW.plusMinutes(10)));
    }

    private Payment pending() {
        checkout(1, 1, "Los Domingos");
        return fakes.findByOrder(1).orElseThrow();
    }

    private TransactionOutcome outcome(Payment payment, PaymentStatus status, String method) {
        return new TransactionOutcome(payment.reference(), status, payment.charge().amountInCents(), "COP",
                new Transaction("tx-1", method, "4242"));
    }

    private Payment approved(String method) {
        return settle.settle(outcome(pending(), PaymentStatus.APPROVED, method)).orElseThrow();
    }

    @Test
    void whenTheOrderIsNew_shouldCreateOneCharge() {
        assertThat(checkout(1, 1, "Los Domingos")).isTrue();
        assertThat(checkout(1, 1, "Los Domingos")).isFalse();

        assertThat(fakes.payments).singleElement().satisfies(p -> {
            assertThat(p.charge().amountInCents()).isEqualTo(2_000_000);
            assertThat(p.charge().description()).isEqualTo("1 boleta · Los Domingos");
        });
    }

    @Test
    void whenTheTitleIsTooLong_shouldShortenTheDescription() {
        checkout(1, 2, "x".repeat(400));

        assertThat(fakes.payments.getFirst().charge().description()).startsWith("2 boletas · x").hasSize(255);
    }

    @Test
    void whenTheResultArrivesTwice_shouldAnnounceItOnce() {
        final Payment payment = pending();

        settle.settle(outcome(payment, PaymentStatus.APPROVED, "CARD"));
        settle.settle(outcome(payment, PaymentStatus.DECLINED, "CARD"));

        assertThat(fakes.settled).singleElement().extracting(Payment::status).isEqualTo(PaymentStatus.APPROVED);
    }

    @Test
    void whenTheTransactionIsStillPending_shouldKeepItWithoutAnnouncing() {
        final Payment payment = settle.settle(outcome(pending(), PaymentStatus.PENDING, "PSE")).orElseThrow();

        assertThat(payment.transaction().id()).isEqualTo("tx-1");
        assertThat(fakes.settled).isEmpty();
    }

    @Test
    void whenTheReferenceIsNotOurs_shouldIgnoreIt() {
        assertThat(settle.settle(new TransactionOutcome("api-drinks-1", PaymentStatus.APPROVED, 1, "COP",
                new Transaction("t", "CARD", null)))).isEmpty();
    }

    @Test
    void whenTheOwnerReturns_shouldSettleThePayment() {
        fakes.remote = outcome(pending(), PaymentStatus.APPROVED, "CARD");

        assertThat(verify.verify(ANA, "tx-1").status()).isEqualTo(PaymentStatus.APPROVED);
        assertThatThrownBy(() -> verify.verify("otra@example.com", "tx-1")).isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void whenTheTransactionDoesNotExist_shouldNotFindThePayment() {
        assertThatThrownBy(() -> verify.verify(ANA, "nada")).isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void whenANotificationBringsAResult_shouldSettleThePayment() {
        fakes.remote = outcome(pending(), PaymentStatus.DECLINED, "CARD");

        new ReceiveNotificationUseCase(fakes, settle).receive("{}");

        assertThat(fakes.settled).singleElement().extracting(Payment::status).isEqualTo(PaymentStatus.DECLINED);
    }

    @Test
    void whenNobodyReported_shouldAskTheGateway() {
        final Payment payment = pending();
        fakes.remote = outcome(payment, PaymentStatus.PENDING, "PSE");
        reconcile.reconcile();
        fakes.remote = outcome(payment, PaymentStatus.APPROVED, "PSE");
        reconcile.reconcile();

        assertThat(fakes.lookups).containsExactly(payment.reference(), "tx-1");
        assertThat(fakes.settled).hasSize(1);
    }

    @Test
    void whenPaidByCard_shouldVoidOnlyOnce() {
        approved("CARD");

        assertThat(refund.refund(1).orElseThrow().refund().status()).isEqualTo(Refund.Status.VOIDED);
        assertThat(refund.refund(1).orElseThrow().status()).isEqualTo(PaymentStatus.VOIDED);
        assertThat(fakes.voided).containsExactly("tx-1");
    }

    @Test
    void whenTheGatewayRefuses_shouldRequireAManualRefund() {
        approved("CARD");
        fakes.refusal = "x".repeat(400);

        final Refund result = refund.refund(1).orElseThrow().refund();

        assertThat(result.status()).isEqualTo(Refund.Status.MANUAL_REQUIRED);
        assertThat(result.detail()).hasSize(255);
    }

    @Test
    void whenTheVoidWasDoneButItsAnswerGotLost_shouldNotAskForAManualRefund() {
        final Payment payment = approved("CARD");
        fakes.refusal = "Wompi respondió 422: la transacción ya está anulada";
        fakes.remote = outcome(payment, PaymentStatus.VOIDED, "CARD");

        final Payment refunded = refund.refund(1).orElseThrow();

        assertThat(refunded.refund().status()).isEqualTo(Refund.Status.VOIDED);
        assertThat(refunded.status()).isEqualTo(PaymentStatus.VOIDED);
        assertThat(fakes.lookups).containsExactly("tx-1");
    }

    @Test
    void whenTheGatewayRefusesAndCannotBeAsked_shouldKeepTheRefundPending() {
        approved("CARD");
        fakes.refusal = "Wompi respondió 422";
        fakes.down = true;

        assertThatThrownBy(() -> refund.refund(1)).isInstanceOf(GatewayUnavailableException.class);
        assertThat(fakes.payments.getFirst().refund()).isNull();
    }

    @Test
    void whenNotPaidByCard_shouldRequireAManualRefund() {
        approved("NEQUI");

        assertThat(refund.refund(1).orElseThrow().refund().status()).isEqualTo(Refund.Status.MANUAL_REQUIRED);
        assertThat(fakes.voided).isEmpty();
    }

    @Test
    void whenNothingWasCharged_shouldNotRefund() {
        pending();

        assertThat(refund.refund(1).orElseThrow().refund()).isNull();
        assertThat(refund.refund(99)).isEmpty();
    }

    @Test
    void whenTheRechargeIsOutOfRange_shouldRejectIt() {
        assertThatThrownBy(() -> recharge.create(ANA, 9_999)).isInstanceOf(InvalidRechargeException.class);
        assertThatThrownBy(() -> recharge.create(ANA, 1_000_001)).isInstanceOf(InvalidRechargeException.class)
                .extracting("code").isEqualTo(InvalidRechargeException.CODE);
    }

    @Test
    void whenARechargeIsPaid_shouldNotAnnounceIt() {
        final Payment payment = recharge.create(ANA, 50_000);

        settle.settle(outcome(payment, PaymentStatus.APPROVED, "CARD"));

        assertThat(payment.charge().amountInCents()).isEqualTo(5_000_000);
        assertThat(fakes.settled).isEmpty();
    }

    @Test
    void whenAskingForPayments_shouldOnlyShowOwnOnes() {
        final Payment payment = pending();

        assertThat(find.byOwner(ANA)).containsExactly(payment);
        assertThat(find.byOrder(1, ANA)).isEqualTo(payment);
        assertThatThrownBy(() -> find.byOrder(1, "otra@example.com")).isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void whenAlreadyPaid_shouldNotOfferTheCheckoutLink() {
        assertThat(find.checkoutUrl(pending())).isPresent();
        assertThat(find.checkoutUrl(approved("CARD"))).isEmpty();
    }
}
