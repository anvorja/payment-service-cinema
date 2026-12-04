package co.cinemaplus.payments;

import java.util.Arrays;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payments")
public record Settings(
        String databaseUrl, boolean migrateOnStart, String jwtSecret, String internalToken, String blacklistEnabled,
        String corsOrigins, String redirectUrl, String referencePrefix, String currency,
        int rechargeTtlMinutes, int rechargeMin, int rechargeMax,
        int reconcileIntervalSeconds, int reconcileGraceMinutes, Kafka kafka, Wompi wompi) {

    public record Kafka(String bootstrapServers, String securityProtocol, String apiKey, String apiSecret,
                        String groupId) {
        boolean configured() {
            return !bootstrapServers.isBlank();
        }
    }

    public record Wompi(String publicKey, String privateKey, String integritySecret, String eventsSecret,
                        String apiUrl, String checkoutUrl, double timeoutSeconds) {}

    List<String> corsOriginList() {
        return Arrays.stream(corsOrigins.split(",")).map(String::strip).filter(o -> !o.isEmpty())
                .map(o -> o.replaceAll("/+$", "")).toList();
    }
}
