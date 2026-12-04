package co.cinemaplus.payments.api;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payments.api")
public record ApiSettings(String jwtSecret, String internalToken, List<String> corsOrigins, boolean checkRevokedTokens) { }
