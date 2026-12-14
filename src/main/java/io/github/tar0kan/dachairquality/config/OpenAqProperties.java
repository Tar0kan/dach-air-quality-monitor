package io.github.tar0kan.dachairquality.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Binds to the "openaq" prefix in application.yml
 */
@Validated
@ConfigurationProperties(prefix = "openaq")
public record OpenAqProperties(
        @NotBlank(message = "OPENAQ_API_KEY is not set. Copy .env.example to .env and add a key "
                + "(free at https://explore.openaq.org/register).")
        String apiKey,

        @NotBlank(message = "openaq.base-url must be set")
        String baseUrl,

        List<Integer> countryIds,

        @Positive(message = "openaq.locations-page-size must be positive")
        int locationsPageSize,

        @Positive(message = "openaq.measurements-page-size must be positive")
        int measurementsPageSize
) {
}
