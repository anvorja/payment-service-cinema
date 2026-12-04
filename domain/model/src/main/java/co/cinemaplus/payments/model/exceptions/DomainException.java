package co.cinemaplus.payments.model.exceptions;

/** code es estable y forma parte del contrato de la API. */
public abstract class DomainException extends RuntimeException {
    private final String code;

    protected DomainException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
