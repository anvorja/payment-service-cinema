package co.cinemaplus.payments.model.payment;

public enum PaymentStatus {
    PENDING, APPROVED, DECLINED, VOIDED, ERROR;

    public boolean isFinal() {
        return this != PENDING;
    }
}
