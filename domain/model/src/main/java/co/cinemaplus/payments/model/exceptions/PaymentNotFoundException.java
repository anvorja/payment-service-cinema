package co.cinemaplus.payments.model.exceptions;

public class PaymentNotFoundException extends DomainException {
    public static final String CODE = "PAYMENT_NOT_FOUND";

    public PaymentNotFoundException() {
        super(CODE, "Pago no encontrado");
    }
}
