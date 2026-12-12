package ai.mobiuslab.cluster;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** CORS for frontend dev servers on other origins/computers ({@code mobius.cors.origins}, comma-separated patterns). */
@Configuration
public class LanCorsConfig implements WebMvcConfigurer {

    private final String[] origins;

    /** Creates the config from {@code mobius.cors.origins} (default {@code http://localhost:55173}). */
    public LanCorsConfig(@Value("${mobius.cors.origins:http://localhost:55173}") String origins) {
        this.origins = Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    /** Allows the configured origins on every /api path, including the researcher identity header. */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**").allowedOriginPatterns(origins)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*").exposedHeaders("X-Mobius-Researcher").allowCredentials(false).maxAge(3600);
    }
}
