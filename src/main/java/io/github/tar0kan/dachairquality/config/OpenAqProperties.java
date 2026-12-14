package io.github.tar0kan.dachairquality.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Binds to the "openaq" prefix in application.yml.
 * The API key is read from an environment variable (OPENAQ_API_KEY) via
 * ${OPENAQ_API_KEY} in application.yml - it is never hardcoded or committed.
 * <p>
 * Validated so a missing key stops startup outright. The yml falls back to an empty
 * string, which previously let the app boot looking perfectly healthy and then fail
 * every single OpenAQ call with a 401 - the logs filled with skipped stations and said
 * nothing about the actual cause. Failing fast at startup is far cheaper to diagnose.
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
