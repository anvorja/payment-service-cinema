package co.cinemaplus.payments.api;

import co.cinemaplus.payments.api.PaymentResponses.RefundView;
import co.cinemaplus.payments.usecase.refundpayment.RefundPaymentUseCase;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Rutas para otros servicios y para la plataforma. */
@RestController
public class InternalController {
    private final RefundPaymentUseCase refundPayment;

    public InternalController(RefundPaymentUseCase refundPayment) {
        this.refundPayment = refundPayment;
    }

    @PostMapping("/internal/refunds")
    public RefundView refund(@RequestBody RefundRequest request) {
        return RefundView.of(refundPayment.refund(request.orderId()));
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "healthy", "service", "payment-service", "runtime", "spring");
    }

    public record RefundRequest(int orderId) { }
}
