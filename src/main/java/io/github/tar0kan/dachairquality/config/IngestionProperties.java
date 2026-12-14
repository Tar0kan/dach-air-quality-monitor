package io.github.tar0kan.dachairquality.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "ingestion")
public record IngestionProperties(
        /** How far back to re-fetch on every run, to catch late-arriving/out-of-order data */
        Duration overlap,
        /** Window to pull on a sensor's very first ingestion run */
        Duration initialBackfill,
        /** Pause between consecutive per-sensor OpenAQ calls */
        Duration requestDelay,
        Duration maxStationStaleness,
        boolean syncStationsOnStartup
) {
}
