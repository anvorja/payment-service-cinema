package co.cinemaplus.payments.model.payment;

import java.time.Duration;

/** Reglas configurables de los cobros. */
public record PaymentPolicy(String referencePrefix, String currency, int minRecharge, int maxRecharge,
                            Duration rechargeLifetime, Duration reconcileGrace) { }
