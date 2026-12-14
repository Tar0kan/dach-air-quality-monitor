package io.github.tar0kan.dachairquality.api.dto;

import java.util.List;

public record StationSummaryDto(
        Long id,
        String name,
        String countryCode,
        Double latitude,
        Double longitude,
        String providerName,
        boolean lowCostSensor,
        List<LatestReadingDto> latestReadings
) {
}
