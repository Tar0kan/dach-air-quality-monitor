package io.github.tar0kan.dachairquality.api.dto;

import java.time.Instant;

public record ReadingDto(Instant measuredFrom, Instant measuredTo, Double value) {
}
