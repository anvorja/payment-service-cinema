package co.cinemaplus.payments.model.payment;

/** Lo que dice la pasarela de una transacción. */
public record TransactionOutcome(String reference, PaymentStatus status, int amountInCents, String currency,
                                 Transaction transaction) { }
