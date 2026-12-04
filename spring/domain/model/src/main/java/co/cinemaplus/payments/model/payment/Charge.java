package co.cinemaplus.payments.model.payment;

import java.time.OffsetDateTime;

/** Lo que se cobra y hasta cuándo se puede pagar. */
public record Charge(String description, int amountInCents, String currency, OffsetDateTime expiresAt) { }
