package co.cinemaplus.payments.model.exceptions;

public class GatewayUnavailableException extends DomainException {
    public static final String CODE = "GATEWAY_UNAVAILABLE";

    public GatewayUnavailableException() {
        super(CODE, "La pasarela de pagos no responde. Intenta de nuevo.");
    }
}
