package co.cinemaplus.payments.model.exceptions;

public class InvalidNotificationException extends DomainException {
    public static final String CODE = "INVALID_NOTIFICATION";

    public InvalidNotificationException() {
        super(CODE, "Invalid event checksum");
    }
}
