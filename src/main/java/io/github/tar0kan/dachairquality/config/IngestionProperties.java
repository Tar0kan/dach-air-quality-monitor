package io.github.tar0kan.dachairquality.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "ingestion")
public record IngestionProperties(
        /** How far back to re-fetch on every run, to catch late-arriving/out-of-order data. */
        Duration overlap,
        /** Window to pull on a sensor's very first ingestion run (no watermark yet). */
        Duration initialBackfill,
        /** Pause between consecutive per-sensor OpenAQ calls, to stay under their rate limit. */
        Duration requestDelay,
        /**
         * A station whose newest reading is older than this is parked as INACTIVE and left
         * out of ingestion. OpenAQ keeps DACH locations that stopped reporting years ago;
         * without this we'd spend most of our rate-limit budget on stations that can't return data.
         */
        Duration maxStationStaleness,
        /** Run a station sync right after startup instead of waiting for the daily cron. */
        boolean syncStationsOnStartup
) {
}
