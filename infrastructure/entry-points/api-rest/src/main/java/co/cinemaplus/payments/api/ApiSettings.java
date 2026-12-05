package co.cinemaplus.payments.api;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payments.api")
/** jwksUri: las claves públicas de auth-service, que firma los tokens con RS256. jwtIssuer: el emisor que se exige. */
public record ApiSettings(String jwksUri, String jwtIssuer, String internalToken, List<String> corsOrigins,
                          boolean checkRevokedTokens) { }
