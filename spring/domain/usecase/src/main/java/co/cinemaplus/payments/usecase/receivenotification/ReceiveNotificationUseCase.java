package co.cinemaplus.payments.usecase.receivenotification;

import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import co.cinemaplus.payments.usecase.settlepayment.SettlePaymentUseCase;

/** Aviso de la pasarela. La confianza viene de su firma. */
public class ReceiveNotificationUseCase {
    private final PaymentGateway gateway;
    private final SettlePaymentUseCase settlePayment;

    public ReceiveNotificationUseCase(PaymentGateway gateway, SettlePaymentUseCase settlePayment) {
        this.gateway = gateway;
        this.settlePayment = settlePayment;
    }

    public void receive(String body) {
        gateway.readNotification(body).ifPresent(settlePayment::settle);
    }
}
