package co.cinemaplus.payments.model.payment.gateways;

import co.cinemaplus.payments.model.payment.Payment;

/** Avisos a los demás servicios. Se guardan con la transacción en curso: no se pierden. */
public interface PaymentEvents {
    void settled(Payment payment);

    /** No se pudo iniciar el cobro de una compra. */
    void rejected(String orderContext, String reason);

    /** Aparta un mensaje que no se pudo procesar. */
    void discarded(String topic, String message, String error);
}
