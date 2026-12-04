package co.cinemaplus.payments.wompi;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payments.wompi")
public record WompiSettings(String publicKey, String privateKey, String integritySecret, String eventsSecret,
                            String apiUrl, String checkoutUrl, String redirectUrl, double timeoutSeconds) {
    private static final int MILLIS = 1000;

    Duration timeout() {
        return Duration.ofMillis((long) (timeoutSeconds * MILLIS));
    }
}
