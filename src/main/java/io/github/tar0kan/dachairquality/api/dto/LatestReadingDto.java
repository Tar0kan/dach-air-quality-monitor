package io.github.tar0kan.dachairquality.api.dto;

import java.time.Instant;

public record LatestReadingDto(
        String parameter,
        String units,
        Double value,
        Instant measuredTo
) {
}
