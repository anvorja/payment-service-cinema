package co.cinemaplus.payments.api;

import co.cinemaplus.payments.api.PaymentResponses.CheckoutView;
import co.cinemaplus.payments.api.PaymentResponses.PaymentView;
import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.usecase.createrecharge.CreateRechargeUseCase;
import co.cinemaplus.payments.usecase.findpayments.FindPaymentsUseCase;
import co.cinemaplus.payments.usecase.receivenotification.ReceiveNotificationUseCase;
import co.cinemaplus.payments.usecase.verifypayment.VerifyPaymentUseCase;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    private final FindPaymentsUseCase findPayments;
    private final CreateRechargeUseCase createRecharge;
    private final VerifyPaymentUseCase verifyPayment;
    private final ReceiveNotificationUseCase receiveNotification;

    public PaymentController(FindPaymentsUseCase findPayments, CreateRechargeUseCase createRecharge,
                             VerifyPaymentUseCase verifyPayment, ReceiveNotificationUseCase receiveNotification) {
        this.findPayments = findPayments;
        this.createRecharge = createRecharge;
        this.verifyPayment = verifyPayment;
        this.receiveNotification = receiveNotification;
    }

    @GetMapping("/me")
    public List<PaymentView> mine(Authentication user) {
        return findPayments.byOwner(user.getName()).stream().map(PaymentView::of).toList();
    }

    @GetMapping("/orders/{orderId}")
    public CheckoutView byOrder(@PathVariable("orderId") int orderId, Authentication user) {
        return toCheckout(findPayments.byOrder(orderId, user.getName()));
    }

    @PostMapping("/recharges")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckoutView recharge(@RequestBody RechargeRequest request, Authentication user) {
        return toCheckout(createRecharge.create(user.getName(), request.amount()));
    }

    @PostMapping("/verify")
    public PaymentView verify(@RequestBody VerifyRequest request, Authentication user) {
        return PaymentView.of(verifyPayment.verify(user.getName(), request.transactionId()));
    }

    /** Pública: la confianza viene de la firma del aviso. */
    @PostMapping("/webhooks/wompi")
    public Map<String, Boolean> notification(@RequestBody String body) {
        receiveNotification.receive(body);
        return Map.of("received", true);
    }

    private CheckoutView toCheckout(Payment payment) {
        return new CheckoutView(PaymentView.of(payment), findPayments.checkoutUrl(payment).orElse(null));
    }

    public record RechargeRequest(int amount) { }

    public record VerifyRequest(String transactionId) {
        public VerifyRequest {
            if (transactionId == null || transactionId.isBlank()) {
                throw new IllegalArgumentException("transaction_id es obligatorio");
            }
        }
    }
}
