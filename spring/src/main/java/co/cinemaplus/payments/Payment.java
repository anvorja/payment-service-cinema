package co.cinemaplus.payments;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Un cobro por Wompi: las boletas de una compra (orderId) o una recarga de la tarjeta Cinema+. */
public record Payment(
        UUID id, String reference, String kind, Integer orderId, Integer userId, String userEmail, String description,
        int amountInCents, String currency, String status, String transactionId, String paymentMethodType,
        String lastFour, OffsetDateTime expiresAt, String orderContext, String refundStatus, String refundDetail,
        OffsetDateTime createdAt) {

    static final String TICKETS = "tickets";
    static final String RECHARGE = "recharge";

    boolean isFinal() {
        return !"pending".equals(status);
    }
}
