package co.cinemaplus.payments.usecase.refundpayment;

import co.cinemaplus.payments.model.payment.Payment;
import co.cinemaplus.payments.model.payment.PaymentStatus;
import co.cinemaplus.payments.model.payment.Refund;
import co.cinemaplus.payments.model.payment.Transaction;
import co.cinemaplus.payments.model.payment.gateways.PaymentGateway;
import co.cinemaplus.payments.model.payment.gateways.PaymentRepository;
import co.cinemaplus.payments.model.payment.gateways.UnitOfWork;
import java.util.Optional;

/**
 * Devuelve el dinero de una compra cancelada. La pasarela solo anula cobros con tarjeta; el resto se devuelve
 * desde su panel. Pedirlo otra vez no devuelve el dinero dos veces.
 */
public class RefundPaymentUseCase {
    private static final String BY_HAND = "Devolver desde el panel de Wompi.";
    private static final int MAX_DETAIL = 255;

    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final UnitOfWork unitOfWork;

    public RefundPaymentUseCase(PaymentRepository payments, PaymentGateway gateway, UnitOfWork unitOfWork) {
        this.payments = payments;
        this.gateway = gateway;
        this.unitOfWork = unitOfWork;
    }

    /** El pago, con su reembolso si hubo algo que devolver. Vacío si la compra no tiene cobro. */
    public Optional<Payment> refund(int orderId) {
        return unitOfWork.execute(() -> payments.lockByOrder(orderId)
                .map(payment -> isRefundable(payment) ? giveBack(payment) : payment));
    }

    private static boolean isRefundable(Payment payment) {
        return payment.status() == PaymentStatus.APPROVED && payment.refund() == null;
    }

    private Payment giveBack(Payment payment) {
        final Payment refunded = payment.refunded(tryToVoid(payment.transaction()));
        payments.update(refunded);
        return refunded;
    }

    private Refund tryToVoid(Transaction transaction) {
        if (!transaction.isCard()) {
            return byHand("Wompi no anula pagos %s por API. ".formatted(transaction.methodType()));
        }
        return gateway.voidTransaction(transaction.id())
                .map(reason -> byHand("No se pudo anular por API (%s). ".formatted(reason)))
                .orElseGet(() -> new Refund(Refund.Status.VOIDED, "Wompi anuló la transacción con tarjeta."));
    }

    private static Refund byHand(String reason) {
        final String detail = reason + BY_HAND;
        return new Refund(Refund.Status.MANUAL_REQUIRED, detail.substring(0, Math.min(detail.length(), MAX_DETAIL)));
    }
}
