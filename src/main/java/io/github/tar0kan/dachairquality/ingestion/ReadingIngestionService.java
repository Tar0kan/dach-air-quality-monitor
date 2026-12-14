package io.github.tar0kan.dachairquality.ingestion;

import io.github.tar0kan.dachairquality.client.OpenAqClient;
import io.github.tar0kan.dachairquality.client.OpenAqClientException;
import io.github.tar0kan.dachairquality.client.dto.OpenAqLatestValue;
import io.github.tar0kan.dachairquality.client.dto.OpenAqMeasurement;
import io.github.tar0kan.dachairquality.config.IngestionProperties;
import io.github.tar0kan.dachairquality.domain.IngestionJobType;
import io.github.tar0kan.dachairquality.domain.IngestionRun;
import io.github.tar0kan.dachairquality.domain.Sensor;
import io.github.tar0kan.dachairquality.domain.SensorStatus;
import io.github.tar0kan.dachairquality.repository.IngestionRunRepository;
import io.github.tar0kan.dachairquality.repository.ReadingBatchWriter;
import io.github.tar0kan.dachairquality.repository.ReadingRow;
import io.github.tar0kan.dachairquality.repository.SensorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Pulls new measurements for every active sensor since its watermark (last_measured_to),
 * re-checking an overlap window each run to tolerate late-arriving/out-of-order data from
 * upstream providers. See README for the watermark-advancement tradeoff this makes for
 * sensors that have gone quiet.
 */
@Service
public class ReadingIngestionService {

    private static final Logger log = LoggerFactory.getLogger(ReadingIngestionService.class);

    /** Used when OpenAQ returns 429 without a Retry-After header. */
    private static final long DEFAULT_RATE_LIMIT_BACKOFF_MS = 10_000;
    private static final long MAX_RATE_LIMIT_BACKOFF_MS = 90_000;

    /**
     * A full pass over every active sensor takes a long time (we're paced to roughly
     * 1 request/second by OpenAQ's rate limit), and most sensors legitimately return
     * nothing. Without this, a healthy run is indistinguishable from a hung one.
     */
    private static final int PROGRESS_LOG_INTERVAL = 25;

    private final OpenAqClient openAqClient;
    private final SensorRepository sensorRepository;
    private final ReadingBatchWriter readingBatchWriter;
    private final IngestionRunRepository ingestionRunRepository;
    private final IngestionProperties ingestionProperties;

    public ReadingIngestionService(OpenAqClient openAqClient,
                                    SensorRepository sensorRepository,
                                    ReadingBatchWriter readingBatchWriter,
                                    IngestionRunRepository ingestionRunRepository,
                                    IngestionProperties ingestionProperties) {
        this.openAqClient = openAqClient;
        this.sensorRepository = sensorRepository;
        this.readingBatchWriter = readingBatchWriter;
        this.ingestionRunRepository = ingestionRunRepository;
        this.ingestionProperties = ingestionProperties;
    }

    /**
     * The frequent job: one request per live station pulls the newest value for every sensor
     * there at once. A station with six sensors costs one call instead of six, which is what
     * makes a full pass fit inside the refresh interval at OpenAQ's ~1 request/second limit.
     * <p>
     * Trade-off against {@link #ingestAllActiveSensors()}: this only ever sees the newest
     * value, so an outage leaves a gap rather than being backfilled. The nightly per-sensor
     * job exists to fill those in.
     */
    public void ingestLatestForActiveStations() {
        IngestionRun run = IngestionRun.start(IngestionJobType.READING_INGESTION, "latest-active-stations");

        Map<Long, Sensor> sensorsByOpenAqId = sensorRepository.findByStatus(SensorStatus.ACTIVE).stream()
                .collect(Collectors.toMap(Sensor::getOpenAqSensorId, Function.identity(), (first, ignored) -> first));
        List<Long> locationIds = sensorRepository.findDistinctOpenAqLocationIdsByStatus(SensorStatus.ACTIVE);

        long pacingMinutes = (locationIds.size() * ingestionProperties.requestDelay().toMillis()) / 60_000;
        log.info("Pulling latest values for {} live stations covering {} active sensors (~{} min of pacing)",
                locationIds.size(), sensorsByOpenAqId.size(), pacingMinutes);

        int totalInserted = 0;
        int failedStations = 0;
        int processed = 0;

        for (Long locationId : locationIds) {
            try {
                totalInserted += ingestLatestForStation(locationId, sensorsByOpenAqId);
            } catch (OpenAqClientException e) {
                failedStations++;
                log.warn("Skipping station {} this run after error: {}", locationId, e.getMessage());
            }

            processed++;
            if (processed % PROGRESS_LOG_INTERVAL == 0) {
                log.info("Latest-value progress: {}/{} stations, {} readings inserted, {} failed",
                        processed, locationIds.size(), totalInserted, failedStations);
            }

            sleepQuietly(ingestionProperties.requestDelay().toMillis());
        }

        if (failedStations > 0) {
            run.fail("%d of %d stations failed; see logs".formatted(failedStations, locationIds.size()));
        } else {
            run.complete(totalInserted);
        }
        ingestionRunRepository.save(run);
        log.info("Latest-value ingestion finished: {} stations processed, {} readings inserted, {} failed",
                locationIds.size(), totalInserted, failedStations);
    }

    private int ingestLatestForStation(Long locationId, Map<Long, Sensor> sensorsByOpenAqId) {
        List<OpenAqLatestValue> latestValues = openAqClient.fetchLatestForLocation(locationId);

        List<ReadingRow> rows = new ArrayList<>(latestValues.size());
        for (OpenAqLatestValue latest : latestValues) {
            if (latest.value() == null || latest.datetime() == null || latest.datetime().utc() == null) {
                continue;
            }
            Sensor sensor = sensorsByOpenAqId.get(latest.sensorsId());
            if (sensor == null) {
                continue; // a sensor we don't track: inactive, or added upstream since the last station sync
            }
            // The latest endpoint reports a point-in-time value and no period, so from == to
            // rather than inventing an interval we were never told. The backfill path records
            // the real [from, to) windows. The unique index on (sensor_id, measured_from) is
            // what makes re-polling the same hourly value every 30 minutes a no-op.
            Instant measuredAt = latest.datetime().utc();
            rows.add(new ReadingRow(sensor.getId(), measuredAt, measuredAt, latest.value()));
        }

        return readingBatchWriter.insertRows(rows);
    }

    /**
     * The nightly gap-filler: walks every active sensor individually against the measurements
     * endpoint, which does return full history for a window. Slow and request-hungry, which is
     * exactly why it runs once a day rather than on the refresh interval.
     */
    public void ingestAllActiveSensors() {
        IngestionRun run = IngestionRun.start(IngestionJobType.READING_INGESTION, "all-active-sensors");
        List<Sensor> sensors = sensorRepository.findByStatus(SensorStatus.ACTIVE);
        Instant now = Instant.now();
        int totalInserted = 0;
        int failedSensors = 0;
        int processed = 0;

        long pacingMinutes = (sensors.size() * ingestionProperties.requestDelay().toMillis()) / 60_000;
        log.info("Ingesting readings for {} active sensors; the pacing delay alone puts a floor of ~{} min on this pass",
                sensors.size(), pacingMinutes);

        for (Sensor sensor : sensors) {
            try {
                totalInserted += ingestSensorWithRateLimitRetry(sensor, now);
            } catch (OpenAqClientException e) {
                failedSensors++;
                log.warn("Skipping sensor {} this run after error: {}", sensor.getOpenAqSensorId(), e.getMessage());
            }

            processed++;
            if (processed % PROGRESS_LOG_INTERVAL == 0) {
                log.info("Reading ingestion progress: {}/{} sensors, {} readings inserted, {} failed",
                        processed, sensors.size(), totalInserted, failedSensors);
            }

            sleepQuietly(ingestionProperties.requestDelay().toMillis());
        }

        if (failedSensors > 0) {
            run.fail("%d of %d sensors failed; see logs".formatted(failedSensors, sensors.size()));
        } else {
            run.complete(totalInserted);
        }
        ingestionRunRepository.save(run);
        log.info("Reading ingestion finished: {} sensors processed, {} readings inserted, {} failed",
                sensors.size(), totalInserted, failedSensors);
    }

    /**
     * One retry on a 429: OpenAQ's rate limit resets quickly, so a single paced retry
     * recovers almost every sensor instead of permanently skipping it for this run.
     */
    private int ingestSensorWithRateLimitRetry(Sensor sensor, Instant now) {
        try {
            return ingestSensor(sensor, now);
        } catch (OpenAqClientException e) {
            if (!e.isRateLimited()) {
                throw e;
            }
            long backoffMs = e.retryAfterSeconds() != null
                    ? Math.min(e.retryAfterSeconds() * 1000, MAX_RATE_LIMIT_BACKOFF_MS)
                    : DEFAULT_RATE_LIMIT_BACKOFF_MS;
            log.warn("Rate limited by OpenAQ for sensor {}; backing off {} ms and retrying once",
                    sensor.getOpenAqSensorId(), backoffMs);
            sleepQuietly(backoffMs);
            return ingestSensor(sensor, now); // a second failure here propagates and the sensor is skipped
        }
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private int ingestSensor(Sensor sensor, Instant now) {
        Instant from = sensor.getLastMeasuredTo() != null
                ? sensor.getLastMeasuredTo().minus(ingestionProperties.overlap())
                : now.minus(ingestionProperties.initialBackfill());

        if (!from.isBefore(now)) {
            return 0;
        }

        List<OpenAqMeasurement> measurements =
                openAqClient.fetchMeasurements(sensor.getOpenAqSensorId(), from, now);

        if (measurements.isEmpty()) {
            // Deliberately NOT advancing the watermark here: a quiet sensor just gets a
            // wider [from, now) window next run, so if it starts reporting again we still
            // see everything since it last had data. Trade-off: a permanently dead sensor
            // will have an ever-growing query range. Acceptable for v1; a follow-up could
            // flip status to INACTIVE after N consecutive empty runs to cap this.
            return 0;
        }

        int inserted = readingBatchWriter.insertAll(sensor.getId(), measurements);

        Instant maxMeasuredTo = measurements.stream()
                .map(m -> m.period().datetimeTo().utc())
                .max(Instant::compareTo)
                .orElse(sensor.getLastMeasuredTo());
        sensor.setLastMeasuredTo(maxMeasuredTo);
        sensorRepository.save(sensor);

        return inserted;
    }
}
