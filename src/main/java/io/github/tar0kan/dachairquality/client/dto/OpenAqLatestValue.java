package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One entry from /v3/locations/{id}/latest: the most recent value for a single sensor.
 * Unlike a measurement, this carries no period - just the instant the value is for.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqLatestValue(
        Double value,
        OpenAqDateTime datetime,
        Long sensorsId,
        Long locationsId
) {
}
