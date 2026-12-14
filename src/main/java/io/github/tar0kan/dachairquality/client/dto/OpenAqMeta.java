package io.github.tar0kan.dachairquality.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Note: OpenAQ's "found" field is sometimes a number and sometimes a string
 * like ">100" once results are truncated, so it is deliberately not modeled
 * here - pagination instead relies on "did this page come back full".
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OpenAqMeta(Integer page, Integer limit) {
}
