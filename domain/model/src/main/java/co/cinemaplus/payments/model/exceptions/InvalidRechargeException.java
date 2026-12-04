package co.cinemaplus.payments.model.exceptions;

public class InvalidRechargeException extends DomainException {
    public static final String CODE = "INVALID_RECHARGE";

    public InvalidRechargeException(int min, int max) {
        super(CODE, "La recarga debe estar entre %d y %d pesos.".formatted(min, max));
    }
}
