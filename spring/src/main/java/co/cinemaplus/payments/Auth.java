package co.cinemaplus.payments;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.util.Date;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Valida el JWT de auth-service y el token de las rutas internas. */
@Component
public class Auth {
    private static final Logger log = LoggerFactory.getLogger(Auth.class);
    private final Settings settings;
    private final StringRedisTemplate redis;

    Auth(Settings settings, StringRedisTemplate redis) {
        this.settings = settings;
        this.redis = redis;
    }

    /** El email ("sub") es el dueño de los pagos. */
    String email(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new ApiException(403, "Not authenticated");
        }
        String token = authorization.substring(7).strip();
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expires = claims.getExpirationTime();
            Object type = claims.getClaim("type");
            boolean valid = JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    && jwt.verify(new MACVerifier(settings.jwtSecret().getBytes(StandardCharsets.UTF_8)))
                    && (expires == null || expires.after(new Date()))
                    && (type == null || "access".equals(type))
                    && claims.getSubject() != null && !claims.getSubject().isEmpty();
            if (valid && !blacklisted(token)) return claims.getSubject();
        } catch (ParseException | JOSEException e) {
            log.debug("Token inválido: {}", e.getMessage());
        }
        throw new ApiException(401, "Could not validate credentials");
    }

    void internal(String token) {
        String expected = settings.internalToken();
        if (expected.isEmpty() || token == null || !MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(401, "Invalid internal token");
        }
    }

    /** Misma clave que auth-service al cerrar sesión. Sin Redis no se bloquea a nadie. */
    private boolean blacklisted(String token) {
        if (settings.blacklistEnabled().isEmpty()) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey("blacklist:" + WompiGateway.sha256(token)));
        } catch (RuntimeException e) {
            log.warn("Redis no disponible — sin chequeo de blacklist");
            return false;
        }
    }
}
