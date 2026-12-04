package co.cinemaplus.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Casos de uso de pagos con Wompi. */
@Service
public class PaymentService {
    record Refund(String reference, String refundStatus, String detail) {}

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final Map<String, String> FAILURE_REASONS = Map.of(
            "declined", "Wompi rechazó el pago.",
            "voided", "El pago fue anulado.",
            "error", "El pago no se pudo completar en Wompi.");
    private static final String[] FAILED_FIELDS =
            {"order_id", "user_id", "user_email", "movie_id", "quantity", "total_amount"};

    private final PaymentRepository payments;
    private final Outbox outbox;
    private final WompiGateway wompi;
    private final Settings settings;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    PaymentService(PaymentRepository payments, Outbox outbox, WompiGateway wompi, Settings settings, ObjectMapper json,
                   TransactionTemplate tx) {
        this.payments = payments;
        this.outbox = outbox;
        this.wompi = wompi;
        this.settings = settings;
        this.json = json;
        this.tx = tx;
    }

    // ── Crear cobros ─────────────────────────────────────────────────────────

    /** Idempotente por order_id: un payment.initiated repetido no crea otro cobro. */
    void startTicketCheckout(JsonNode context, double amount, OffsetDateTime expiresAt) {
        int orderId = context.required("order_id").intValue();
        int quantity = Math.max(context.path("quantity").asInt(1), 1);
        String title = context.path("movie_title").asText("Cine");
        String description = quantity + (quantity == 1 ? " boleta · " : " boletas · ") + title;
        Payment p = newPayment(Payment.TICKETS, orderId, context.hasNonNull("user_id") ? context.get("user_id").asInt() : null,
                context.required("user_email").asText(), description, PaymentRules.toCents(amount), expiresAt,
                context.toString());
        if (payments.insert(p)) log.info("Cobro de boletas creado | order_id={} | ref={}", orderId, p.reference());
    }

    Payment createRecharge(String email, int amount) {
        if (amount < settings.rechargeMin() || amount > settings.rechargeMax()) {
            throw new ApiException(422, "La recarga debe estar entre %d y %d pesos."
                    .formatted(settings.rechargeMin(), settings.rechargeMax()));
        }
        Payment p = newPayment(Payment.RECHARGE, null, null, email, "Recarga tarjeta Cinema+",
                PaymentRules.toCents(amount), OffsetDateTime.now().plusMinutes(settings.rechargeTtlMinutes()), null);
        payments.insert(p);
        log.info("Recarga Cinema+ creada | ref={}", p.reference());
        return p;
    }

    private Payment newPayment(String kind, Integer orderId, Integer userId, String email, String description, int cents,
                               OffsetDateTime expiresAt, String context) {
        return new Payment(UUID.randomUUID(), settings.referencePrefix() + "-" + UUID.randomUUID(), kind, orderId,
                userId, email, limit(description), cents, settings.currency(), "pending", null, null, null, expiresAt,
                context, null, null, OffsetDateTime.now());
    }

    // ── Resultados de Wompi ──────────────────────────────────────────────────

    /**
     * Aplica lo que dice Wompi. Llega por el webhook, al volver de Wompi y por el reconciliador: el bloqueo de
     * fila hace que solo uno publique. El resultado y su evento se guardan juntos (outbox).
     */
    Optional<Payment> applyOutcome(Outcome o) {
        Optional<Payment> result = tx.execute(status -> payments.byReferenceForUpdate(o.reference()).map(p -> {
            Optional<String> settled = PaymentRules.settledStatus(p, o);
            boolean first = p.transactionId() == null;
            if (!first && settled.isEmpty()) return p;
            payments.saveOutcome(p, settled.orElse(p.status()), first ? o.transactionId() : p.transactionId(),
                    first ? o.paymentMethodType() : p.paymentMethodType(), first ? o.lastFour() : p.lastFour());
            Payment updated = payments.byReference(o.reference()).orElseThrow();
            if (settled.isPresent()) {
                log.info("Pago {} | ref={} | txn={}", updated.status(), updated.reference(), updated.transactionId());
                if (Payment.TICKETS.equals(p.kind())) enqueueResult(updated);
            }
            return updated;
        }));
        outbox.wake();
        return result;
    }

    private void enqueueResult(Payment p) {
        ObjectNode context = readContext(p);
        if ("approved".equals(p.status())) {
            context.put("transaction_id", p.transactionId());
            context.put("payment_reference", p.reference());
            context.put("payment_method_type", p.paymentMethodType());
            context.put("payment_last_four", p.lastFour() == null ? "****" : p.lastFour());
            outbox.add("payment.success", context);
        } else {
            ObjectNode event = failed(context, FAILURE_REASONS.getOrDefault(p.status(), "El pago no se completó."));
            event.put("transaction_id", p.transactionId());
            event.put("payment_reference", p.reference());
            outbox.add("payment.failed", event);
        }
    }

    /** payment.initiated con un flujo retirado (datos de tarjeta en el evento). */
    void rejectFlow(JsonNode context) {
        ObjectNode event = failed(context, "Medio de pago no soportado. Intenta de nuevo.");
        event.putNull("transaction_id");
        outbox.add("payment.failed", event);
        outbox.wake();
    }

    private ObjectNode failed(JsonNode context, String reason) {
        ObjectNode event = json.createObjectNode();
        for (String field : FAILED_FIELDS) event.set(field, context.get(field));
        return event.put("failure_reason", reason);
    }

    private ObjectNode readContext(Payment p) {
        try {
            return p.orderContext() == null ? json.createObjectNode() : (ObjectNode) json.readTree(p.orderContext());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    Payment verify(String email, String transactionId) {
        Outcome outcome = wompi.fetchTransaction(transactionId).orElseThrow(PaymentService::notFound);
        payments.byReference(outcome.reference()).filter(p -> p.userEmail().equals(email))
                .orElseThrow(PaymentService::notFound);
        return applyOutcome(outcome).orElseThrow(PaymentService::notFound);
    }

    private static ApiException notFound() {
        return new ApiException(404, "Pago no encontrado");
    }

    /** Consulta en Wompi los pagos pendientes, por si no llegó el evento ni la persona volvió. */
    @Scheduled(fixedDelayString = "${payments.reconcile-interval-seconds}", timeUnit = java.util.concurrent.TimeUnit.SECONDS)
    void reconcile() {
        try {
            for (Payment p : payments.pendingSince(OffsetDateTime.now().minusMinutes(settings.reconcileGraceMinutes()))) {
                (p.transactionId() != null ? wompi.fetchTransaction(p.transactionId()) : wompi.findByReference(p.reference()))
                        .ifPresent(this::applyOutcome);
            }
        } catch (RuntimeException e) {
            log.warn("Reconciliador de pagos: {}", e.toString());
        }
    }

    // ── Reembolsos y consultas ───────────────────────────────────────────────

    /** Wompi solo anula por API las transacciones con tarjeta; el resto se devuelve desde su panel. Idempotente. */
    Refund refund(int orderId) {
        return tx.execute(status -> {
            Payment p = payments.byOrderForUpdate(orderId).orElse(null);
            if (p == null) return new Refund(null, null, "No hubo cobro aprobado: no hay nada que devolver.");
            if (p.refundStatus() != null && "approved".equals(p.status())) {
                return new Refund(p.reference(), p.refundStatus(), p.refundDetail());
            }
            if (!"approved".equals(p.status())) {
                return new Refund(p.reference(), p.refundStatus(), "No hubo cobro aprobado: no hay nada que devolver.");
            }
            String newStatus = p.status();
            String refundStatus = "manual_required";
            String detail;
            if ("CARD".equals(p.paymentMethodType()) && p.transactionId() != null) {
                WompiGateway.VoidResult voided = wompi.voidTransaction(p.transactionId());
                if (voided.ok()) {
                    newStatus = "voided";
                    refundStatus = "voided";
                    detail = "Wompi anuló la transacción con tarjeta.";
                } else {
                    detail = "No se pudo anular por API (" + voided.reason() + "). Devolver desde el panel de Wompi.";
                }
            } else {
                detail = "Wompi no anula pagos " + (p.paymentMethodType() == null ? "sin tarjeta" : p.paymentMethodType())
                        + " por API. Devolver desde el panel de Wompi.";
            }
            payments.saveRefund(p, newStatus, refundStatus, limit(detail));
            log.info("Reembolso | order_id={} | ref={} | {}", orderId, p.reference(), refundStatus);
            return new Refund(p.reference(), refundStatus, limit(detail));
        });
    }

    List<Payment> listFor(String email) {
        return payments.byEmail(email);
    }

    Payment byOrder(int orderId, String email) {
        return payments.byOrder(orderId).filter(p -> p.userEmail().equals(email))
                .orElseThrow(() -> new ApiException(404, "Cobro no encontrado"));
    }

    private static String limit(String text) {
        return text.length() <= 255 ? text : text.substring(0, 255);
    }
}
