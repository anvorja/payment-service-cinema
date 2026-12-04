package co.cinemaplus.payments.model.payment;

public record Refund(Status status, String detail) {
    /** VOIDED: la pasarela anuló el cobro. MANUAL_REQUIRED: hay que devolverlo desde su panel. */
    public enum Status { VOIDED, MANUAL_REQUIRED }
}
