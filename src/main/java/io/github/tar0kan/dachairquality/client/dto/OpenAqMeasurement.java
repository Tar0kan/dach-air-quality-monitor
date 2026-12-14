package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqMeasurement(Double value, OpenAqParameter parameter, OpenAqPeriod period) {
}
