package co.cinemaplus.payments;

/** Lo que dice Wompi de una transacción. */
public record Outcome(String reference, String transactionId, String status, int amountInCents, String currency,
                      String paymentMethodType, String lastFour) {}
