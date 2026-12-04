package co.cinemaplus.payments;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentController {
    private static final String API = "/api/v1/payments";

    record PaymentView(String id, String reference, String kind, Integer orderId, String description, double amount,
                       String currency, String status, String transactionId, String paymentMethodType, String lastFour,
                       String refundStatus, OffsetDateTime expiresAt, OffsetDateTime createdAt) {
        static PaymentView of(Payment p) {
            return new PaymentView(p.id().toString(), p.reference(), p.kind(), p.orderId(), p.description(),
                    p.amountInCents() / 100.0, p.currency(), PaymentRules.viewStatus(p, OffsetDateTime.now()),
                    p.transactionId(), p.paymentMethodType(), p.lastFour(), p.refundStatus(), p.expiresAt(), p.createdAt());
        }
    }

    /** checkoutUrl: solo mientras se pueda pagar. */
    record CheckoutView(@JsonUnwrapped PaymentView payment, @JsonInclude String checkoutUrl) {}

    record RechargeRequest(int amount) {}
    record VerifyRequest(String transactionId) {}
    record RefundRequest(int orderId) {}

    private final PaymentService service;
    private final WompiGateway wompi;
    private final Auth auth;
    private final Settings settings;

    PaymentController(PaymentService service, WompiGateway wompi, Auth auth, Settings settings) {
        this.service = service;
        this.wompi = wompi;
        this.auth = auth;
        this.settings = settings;
    }

    @GetMapping(API + "/me")
    List<PaymentView> mine(@RequestHeader(name = "Authorization", required = false) String token) {
        return service.listFor(auth.email(token)).stream().map(PaymentView::of).toList();
    }

    @GetMapping(API + "/orders/{orderId}")
    CheckoutView order(@PathVariable int orderId, @RequestHeader(name = "Authorization", required = false) String token) {
        return checkout(service.byOrder(orderId, auth.email(token)));
    }

    @PostMapping(API + "/recharges")
    @ResponseStatus(HttpStatus.CREATED)
    CheckoutView recharge(@RequestBody RechargeRequest body,
                          @RequestHeader(name = "Authorization", required = false) String token) {
        return checkout(service.createRecharge(auth.email(token), body.amount()));
    }

    @PostMapping(API + "/verify")
    PaymentView verify(@RequestBody VerifyRequest body,
                       @RequestHeader(name = "Authorization", required = false) String token) {
        String email = auth.email(token);
        String id = body.transactionId();
        if (id == null || id.isEmpty() || id.length() > 64) throw new ApiException(422, "transaction_id inválido");
        return PaymentView.of(service.verify(email, id));
    }

    /** Pública: la confianza viene de la firma del evento. */
    @PostMapping(API + "/webhooks/wompi")
    Map<String, Boolean> wompiEvent(@RequestBody JsonNode event) {
        WompiGateway.Event verified = wompi.verifyEvent(event);
        if (!verified.valid()) throw new ApiException(401, "Invalid event checksum");
        verified.outcome().ifPresent(service::applyOutcome);
        return Map.of("received", true);
    }

    @PostMapping("/internal/refunds")
    PaymentService.Refund refund(@RequestBody RefundRequest body,
                                 @RequestHeader(name = "X-Internal-Token", required = false) String token) {
        auth.internal(token);
        return service.refund(body.orderId());
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "healthy", "service", "payment-service", "gateway", "wompi", "runtime", "spring",
                "kafka", settings.kafka().configured() ? "configured" : "disabled");
    }

    private CheckoutView checkout(Payment p) {
        PaymentView view = PaymentView.of(p);
        boolean payable = "pending".equals(view.status()) && p.transactionId() == null;
        return new CheckoutView(view, payable ? wompi.checkoutUrl(p) : null);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> onError(ApiException e) {
        return ResponseEntity.status(e.status).body(Map.of("detail", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> onWompiDown(WompiGateway.Unavailable e) {
        return ResponseEntity.status(503).body(Map.of("detail", "La pasarela de pagos no responde. Intenta de nuevo."));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> onBadBody(HttpMessageNotReadableException e) {
        return ResponseEntity.status(422).body(Map.of("detail", "Cuerpo de la petición inválido"));
    }
}
