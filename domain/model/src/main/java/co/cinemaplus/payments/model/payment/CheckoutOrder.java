package co.cinemaplus.payments.model.payment;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** Pedido de cobro de una compra cuyo cupo ya está reservado. */
public record CheckoutOrder(Order order, Buyer buyer, String title, int quantity, BigDecimal amount,
                            OffsetDateTime expiresAt) { }
