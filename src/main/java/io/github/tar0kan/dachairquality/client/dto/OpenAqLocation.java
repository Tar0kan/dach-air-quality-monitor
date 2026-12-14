package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqLocation(
        Long id,
        String name,
        String locality,
        String timezone,
        OpenAqCountryRef country,
        OpenAqProviderRef provider,
        Boolean isMobile,
        Boolean isMonitor,
        List<OpenAqSensorRef> sensors,
        OpenAqCoordinates coordinates,
        OpenAqDateTime datetimeFirst,
        OpenAqDateTime datetimeLast
) {
}
