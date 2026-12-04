package co.cinemaplus.payments;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class DatabaseConfig {
    /** DATABASE_URL tiene el formato de Python: postgresql://usuario:clave@host:puerto/base. */
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource dataSource(Settings settings) {
        URI url = URI.create(settings.databaseUrl());
        String[] user = url.getRawUserInfo().split(":", 2);
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl("jdbc:postgresql://%s:%d%s%s".formatted(url.getHost(), url.getPort() < 0 ? 5432 : url.getPort(),
                url.getPath(), url.getRawQuery() == null ? "" : "?" + url.getRawQuery()));
        ds.setUsername(URLDecoder.decode(user[0], StandardCharsets.UTF_8));
        ds.setPassword(user.length > 1 ? URLDecoder.decode(user[1], StandardCharsets.UTF_8) : "");
        return ds;
    }

    /** El advisory lock (el mismo de Python) evita que dos réplicas creen el esquema a la vez. */
    @Bean
    SchemaInitializer schema(DataSource ds, Settings settings, TransactionTemplate tx) {
        if (settings.migrateOnStart()) {
            tx.executeWithoutResult(status -> {
                JdbcTemplate jdbc = new JdbcTemplate(ds);
                jdbc.execute("SELECT pg_advisory_xact_lock(72003001)");
                jdbc.execute((java.sql.Connection c) -> {
                    ScriptUtils.executeSqlScript(c, new ClassPathResource("schema-payments.sql"));
                    return null;
                });
            });
        }
        return new SchemaInitializer();
    }

    record SchemaInitializer() {}
}
