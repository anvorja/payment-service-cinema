package co.cinemaplus.payments.config;

import co.cinemaplus.payments.model.payment.PaymentPolicy;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Lo que necesitan los casos de uso y no es un adaptador. */
@Configuration
public class DomainConfig {
    @Bean
    public PaymentPolicy paymentPolicy(PaymentPolicySettings settings) {
        return settings.toPolicy();
    }

    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }
}
