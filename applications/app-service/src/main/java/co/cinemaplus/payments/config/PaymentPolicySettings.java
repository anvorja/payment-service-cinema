package co.cinemaplus.payments.config;

import co.cinemaplus.payments.model.payment.PaymentPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payments.policy")
public record PaymentPolicySettings(String referencePrefix, String currency, int minRecharge, int maxRecharge,
                                    int rechargeMinutes, int reconcileGraceMinutes) {
    PaymentPolicy toPolicy() {
        return new PaymentPolicy(referencePrefix, currency, minRecharge, maxRecharge,
                Duration.ofMinutes(rechargeMinutes), Duration.ofMinutes(reconcileGraceMinutes));
    }
}
