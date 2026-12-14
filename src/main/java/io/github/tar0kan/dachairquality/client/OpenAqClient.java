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
 * Thin wrapper around the OpenAQ v3 API. Handles pagination; does not retry on
 * its own - callers (the ingestion jobs) decide whether/how to retry a failed station.
 */
@Component
public class OpenAqClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAqClient.class);
    private static final DateTimeFormatter ISO_FORMAT = DateTimeFormatter.ISO_INSTANT;

    /**
     * Spring's own read timeout (configured on JdkClientHttpRequestFactory in
     * RestClientConfig) doesn't reliably abort a hung request in every environment -
     * see spring-projects/spring-framework#31911, which only fixed this for one of the
     * two internal request code paths. So we enforce a hard ceiling ourselves here,
     * on top of Spring's: whatever the underlying HttpClient is doing, we stop waiting
     * after NETWORK_CALL_TIMEOUT and move on, instead of blocking the ingestion
     * scheduler thread indefinitely on a single stuck sensor.
     */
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

    /**
     * Fetches every location for a given OpenAQ country ID, following pagination
     * until a page comes back with fewer rows than the page size.
     */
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

    /**
     * Runs one blocking RestClient call on a worker thread and gives up waiting after
     * NETWORK_CALL_TIMEOUT, converting a timeout or any underlying failure into our own
     * exception type. We can't force the JDK HttpClient to actually abandon a stuck
     * socket read (java.net.http doesn't reliably honor thread interruption here), so the
     * worker thread may keep running in the background - but the caller (and the
     * ingestion scheduler thread it runs on) is freed to move on to the next sensor
     * instead of hanging indefinitely.
     */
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

    /**
     * Wraps any RestClient failure into our own exception type so every caller
     * gets consistent skip/retry handling - whether OpenAQ sent back an HTTP error
     * status (429, 500, ...) or the request failed at the network level entirely
     * (timeout, connection reset, etc., which carries no status code or headers).
     */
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

    /**
     * Parses how many seconds to wait before retrying, if the response told us.
     * OpenAQ doesn't send the standard Retry-After header - it uses its own
     * x-ratelimit-reset (seconds until the current rate-limit window resets),
     * documented at https://docs.openaq.org/using-the-api/rate-limits. We check
     * both, in case that ever changes.
     */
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
            return null; // Retry-After can also be an HTTP-date; not handling that form here
        }
    }

    /**
     * Fetches the most recent value for every sensor at one location, in a single request.
     * This is what keeps the map fresh: a station with six sensors costs one call here
     * instead of six against /v3/sensors/{id}/measurements, which matters a great deal
     * when OpenAQ only allows about one request per second.
     * <p>
     * No pagination loop: a location has a handful of sensors, well under one page.
     */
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

    /**
     * Fetches measurements for one sensor in [from, to), paginating as needed.
     * IMPORTANT: always pass an explicit range - the endpoint defaults to returning
     * the OLDEST data first if no datetime_from/datetime_to is given.
     */
    public List<OpenAqMeasurement> fetchMeasurements(long sensorId, Instant from, Instant to) {
        List<OpenAqMeasurement> all = new ArrayList<>();
        int page = 1;
        int pageSize = properties.measurementsPageSize();

        while (true) {
            final int currentPage = page; // page is reassigned below, so the lambda needs its own final copy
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
