package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqCoordinates(Double latitude, Double longitude) {
}
