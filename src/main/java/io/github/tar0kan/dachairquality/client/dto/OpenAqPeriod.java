package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqPeriod(String label, String interval, OpenAqDateTime datetimeFrom, OpenAqDateTime datetimeTo) {
}
