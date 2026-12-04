package co.cinemaplus.payments.model.payment.gateways;

import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.TransactionOutcome;
import java.util.Optional;

/** La pasarela de pagos. Lanza GatewayUnavailableException si no responde. */
public interface PaymentGateway {
    String checkoutUrl(Payment payment);

    Optional<TransactionOutcome> findTransaction(String transactionId);

    Optional<TransactionOutcome> findLatestTransaction(String reference);

    /** Vacío si se anuló; si no, el motivo. */
    Optional<String> voidTransaction(String transactionId);

    /**
     * Comprueba la firma de un aviso y devuelve su resultado, si lo trae. Lanza InvalidNotificationException
     * si la firma no es válida.
     */
    Optional<TransactionOutcome> readNotification(String body);
}
