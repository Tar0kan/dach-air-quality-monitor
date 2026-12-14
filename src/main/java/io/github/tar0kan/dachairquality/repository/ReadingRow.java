package io.github.tar0kan.dachairquality.repository;

import java.time.Instant;

public record ReadingRow(Long sensorId, Instant measuredFrom, Instant measuredTo, double value) {
}
