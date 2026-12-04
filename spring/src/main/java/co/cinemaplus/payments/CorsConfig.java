package co.cinemaplus.payments;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {
    private final Settings settings;

    CorsConfig(Settings settings) {
        this.settings = settings;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (settings.corsOriginList().isEmpty()) return;
        registry.addMapping("/api/**").allowedOrigins(settings.corsOriginList().toArray(String[]::new))
                .allowedMethods("GET", "POST", "OPTIONS").allowedHeaders("Authorization", "Content-Type");
    }
}
