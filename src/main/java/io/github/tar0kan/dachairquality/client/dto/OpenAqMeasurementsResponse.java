package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqMeasurementsResponse(OpenAqMeta meta, List<OpenAqMeasurement> results) {
}
