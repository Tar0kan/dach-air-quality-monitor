package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqDateTime(Instant utc, String local) {
}
