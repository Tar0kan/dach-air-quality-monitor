package io.github.tar0kan.dachairquality.client;

import io.github.tar0kan.dachairquality.client.dto.OpenAqLatestResponse;
import io.github.tar0kan.dachairquality.client.dto.OpenAqLatestValue;
import io.github.tar0kan.dachairquality.client.dto.OpenAqLocation;
import io.github.tar0kan.dachairquality.client.dto.OpenAqLocationsResponse;
import io.github.tar0kan.dachairquality.client.dto.OpenAqMeasurement;
import io.github.tar0kan.dachairquality.client.dto.OpenAqMeasurementsResponse;
import io.github.tar0kan.dachairquality.config.OpenAqProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Thin wrapper around the OpenAQ v3 API. Handles pagination;
 */
@Component
public class OpenAqClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAqClient.class);
    private static final DateTimeFormatter ISO_FORMAT = DateTimeFormatter.ISO_INSTANT;
    private static final Duration NETWORK_CALL_TIMEOUT = Duration.ofSeconds(35);
    private static final ExecutorService NETWORK_EXECUTOR = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "openaq-http-call");
        thread.setDaemon(true);
        return thread;
    });

    private final RestClient restClient;
    private final OpenAqProperties properties;

    public OpenAqClient(RestClient openAqRestClient, OpenAqProperties properties) {
        this.restClient = openAqRestClient;
        this.properties = properties;
    }

    public List<OpenAqLocation> fetchLocationsForCountry(int countryId) {
        List<OpenAqLocation> all = new ArrayList<>();
        int page = 1;
        int pageSize = properties.locationsPageSize();

        while (true) {
            final int currentPage = page; // page is reassigned below, so the lambda needs its own final copy
            OpenAqLocationsResponse response = callWithHardTimeout(() -> restClient.get()
                            .uri(uriBuilder -> uriBuilder
                                    .path("/v3/locations")
                                    .queryParam("countries_id", countryId)
                                    .queryParam("limit", pageSize)
                                    .queryParam("page", currentPage)
                                    .build())
                            .retrieve()
                            .body(OpenAqLocationsResponse.class),
                    "Failed to fetch locations for country %d (page %d)".formatted(countryId, page));

            List<OpenAqLocation> results = response == null || response.results() == null
                    ? List.of() : response.results();
            all.addAll(results);

            if (results.size() < pageSize) {
                break;
            }
            page++;
        }

        log.info("Fetched {} locations for OpenAQ country id {}", all.size(), countryId);
        return all;
    }

    private static <T> T callWithHardTimeout(Supplier<T> call, String contextMessage) {
        Future<T> future = NETWORK_EXECUTOR.submit(call::get);
        try {
            return future.get(NETWORK_CALL_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new OpenAqClientException(
                    "%s: timed out after %ds".formatted(contextMessage, NETWORK_CALL_TIMEOUT.toSeconds()), e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RestClientException restClientException) {
                throw wrapClientException(restClientException, contextMessage);
            }
            throw new OpenAqClientException("%s: %s".formatted(contextMessage, cause.getMessage()), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OpenAqClientException("%s: interrupted while waiting for response".formatted(contextMessage), e);
        }
    }

    private static OpenAqClientException wrapClientException(RestClientException e, String contextMessage) {
        if (e instanceof RestClientResponseException responseException) {
            int status = responseException.getStatusCode().value();
            return new OpenAqClientException(
                    "%s: HTTP %d".formatted(contextMessage, status),
                    e, status, parseRetryAfterSeconds(responseException));
        }
        return new OpenAqClientException(
                "%s: %s".formatted(contextMessage, e.getMessage()), e, -1, null);
    }

    private static Long parseRetryAfterSeconds(RestClientResponseException e) {
        if (e.getResponseHeaders() == null) {
            return null;
        }
        String header = e.getResponseHeaders().getFirst("Retry-After");
        if (header == null) {
            header = e.getResponseHeaders().getFirst("x-ratelimit-reset");
        }
        if (header == null) {
            return null;
        }
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException parseError) {
            return null;
        }
    }

    public List<OpenAqLatestValue> fetchLatestForLocation(long locationId) {
        OpenAqLatestResponse response = callWithHardTimeout(() -> restClient.get()
                        .uri(uriBuilder -> uriBuilder
                                .path("/v3/locations/{locationId}/latest")
                                .queryParam("limit", properties.measurementsPageSize())
                                .build(locationId))
                        .retrieve()
                        .body(OpenAqLatestResponse.class),
                "Failed to fetch latest values for location %d".formatted(locationId));

        return response == null || response.results() == null ? List.of() : response.results();
    }

    public List<OpenAqMeasurement> fetchMeasurements(long sensorId, Instant from, Instant to) {
        List<OpenAqMeasurement> all = new ArrayList<>();
        int page = 1;
        int pageSize = properties.measurementsPageSize();

        while (true) {
            final int currentPage = page;
            OpenAqMeasurementsResponse response = callWithHardTimeout(() -> restClient.get()
                            .uri(uriBuilder -> uriBuilder
                                    .path("/v3/sensors/{sensorId}/measurements")
                                    .queryParam("datetime_from", ISO_FORMAT.format(from))
                                    .queryParam("datetime_to", ISO_FORMAT.format(to))
                                    .queryParam("limit", pageSize)
                                    .queryParam("page", currentPage)
                                    .build(sensorId))
                            .retrieve()
                            .body(OpenAqMeasurementsResponse.class),
                    "Failed to fetch measurements for sensor %d (page %d)".formatted(sensorId, page));

            List<OpenAqMeasurement> results = response == null || response.results() == null
                    ? List.of() : response.results();
            all.addAll(results);

            if (results.size() < pageSize) {
                break;
            }
            page++;
        }

        return all;
    }
}
