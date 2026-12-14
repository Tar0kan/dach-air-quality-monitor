package io.github.tar0kan.dachairquality.repository;

import java.time.Instant;

/**
 * One row destined for the readings table, already resolved to our own sensor id.
 * Lets the batch writer serve both ingestion paths (period-based measurements and
 * point-in-time latest values) without either one knowing about the other's DTOs.
 */
public record ReadingRow(Long sensorId, Instant measuredFrom, Instant measuredTo, double value) {
}
