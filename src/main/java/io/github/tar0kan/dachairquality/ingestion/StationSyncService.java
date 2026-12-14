package io.github.tar0kan.dachairquality.ingestion;

import io.github.tar0kan.dachairquality.client.OpenAqClient;
import io.github.tar0kan.dachairquality.client.OpenAqClientException;
import io.github.tar0kan.dachairquality.client.dto.OpenAqLocation;
import io.github.tar0kan.dachairquality.client.dto.OpenAqSensorRef;
import io.github.tar0kan.dachairquality.config.IngestionProperties;
import io.github.tar0kan.dachairquality.config.OpenAqProperties;
import io.github.tar0kan.dachairquality.domain.*;
import io.github.tar0kan.dachairquality.repository.IngestionRunRepository;
import io.github.tar0kan.dachairquality.repository.SensorRepository;
import io.github.tar0kan.dachairquality.repository.StationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Keeps the local stations/sensors tables in sync with OpenAQ's location list for
 * Germany, Austria and Switzerland. Pure upsert - never deletes a station OpenAQ
 * stops returning, since historical readings should stay queryable.
 */
@Service
public class StationSyncService {

    private static final Logger log = LoggerFactory.getLogger(StationSyncService.class);

    /** Provider names known to be official/reference-grade government networks. */
    private static final String REFERENCE_PROVIDER_PREFIX = "EEA";

    private final OpenAqClient openAqClient;
    private final OpenAqProperties openAqProperties;
    private final IngestionProperties ingestionProperties;
    private final StationRepository stationRepository;
    private final SensorRepository sensorRepository;
    private final IngestionRunRepository ingestionRunRepository;

    public StationSyncService(OpenAqClient openAqClient,
                               OpenAqProperties openAqProperties,
                               IngestionProperties ingestionProperties,
                               StationRepository stationRepository,
                               SensorRepository sensorRepository,
                               IngestionRunRepository ingestionRunRepository) {
        this.openAqClient = openAqClient;
        this.openAqProperties = openAqProperties;
        this.ingestionProperties = ingestionProperties;
        this.stationRepository = stationRepository;
        this.sensorRepository = sensorRepository;
        this.ingestionRunRepository = ingestionRunRepository;
    }

    public void syncAllCountries() {
        for (Integer countryId : openAqProperties.countryIds()) {
            IngestionRun run = IngestionRun.start(IngestionJobType.STATION_SYNC, "countryId=" + countryId);
            try {
                int count = syncCountry(countryId);
                run.complete(count);
                log.info("Station sync finished for country {}: {} locations processed", countryId, count);
            } catch (OpenAqClientException e) {
                log.error("Station sync failed for country {}", countryId, e);
                run.fail(e.getMessage());
            } finally {
                ingestionRunRepository.save(run);
            }
        }
    }

    // Not wrapped in a single @Transactional: each upsertStation/upsertSensor call below
    // already commits via Spring Data's per-method transaction, so a failure partway
    // through a country just leaves the rest to be picked up (idempotently) next run,
    // rather than rolling back everything already synced for that country.
    private int syncCountry(int countryId) {
        var locations = openAqClient.fetchLocationsForCountry(countryId);
        for (OpenAqLocation location : locations) {
            upsertStation(location);
        }
        return locations.size();
    }

    private void upsertStation(OpenAqLocation location) {
        Station station = stationRepository.findByOpenAqLocationId(location.id())
                .orElseGet(Station::new);

        station.setOpenAqLocationId(location.id());
        station.setName(resolveStationName(location));
        station.setLocality(location.locality());
        station.setCountryCode(location.country() != null ? location.country().code() : null);
        station.setLatitude(location.coordinates() != null ? location.coordinates().latitude() : null);
        station.setLongitude(location.coordinates() != null ? location.coordinates().longitude() : null);
        station.setTimezone(location.timezone());
        String providerName = location.provider() != null ? location.provider().name() : null;
        station.setProviderName(providerName);
        station.setLowCostSensor(providerName == null || !providerName.startsWith(REFERENCE_PROVIDER_PREFIX));
        station.setMobile(Boolean.TRUE.equals(location.isMobile()));

        Station saved = stationRepository.save(station);

        boolean live = isReportingRecently(location);
        if (location.sensors() != null) {
            for (OpenAqSensorRef sensorRef : location.sensors()) {
                upsertSensor(saved, sensorRef, live);
            }
        }
    }

    /**
     * OpenAQ never drops a location that goes quiet - a sampling of DACH stations turned up
     * ones whose newest value is from 2016 and 2024, alongside live ones reporting hourly.
     * Polling the dead ones would burn most of our rate-limit budget for nothing, so they're
     * parked as INACTIVE here. Status is recomputed on every sync rather than set once, so a
     * station that starts reporting again flips back to ACTIVE on its own.
     */
    private boolean isReportingRecently(OpenAqLocation location) {
        Instant newestValue = location.datetimeLast() != null ? location.datetimeLast().utc() : null;
        return newestValue != null
                && newestValue.isAfter(Instant.now().minus(ingestionProperties.maxStationStaleness()));
    }

    /**
     * OpenAQ doesn't guarantee a name for every location (some crowdsourced networks,
     * e.g. HabitatMap, omit it entirely). Our schema requires one, so fall back to a
     * generated label rather than failing the whole sync on a single bad record.
     */
    private String resolveStationName(OpenAqLocation location) {
        if (location.name() != null && !location.name().isBlank()) {
            return location.name();
        }
        String providerName = location.provider() != null ? location.provider().name() : null;
        return providerName != null
                ? "%s station (id %d)".formatted(providerName, location.id())
                : "Unnamed station (id %d)".formatted(location.id());
    }

    private void upsertSensor(Station station, OpenAqSensorRef sensorRef, boolean stationIsLive) {
        Sensor sensor = sensorRepository.findByOpenAqSensorId(sensorRef.id())
                .orElseGet(Sensor::new);

        sensor.setOpenAqSensorId(sensorRef.id());
        sensor.setStation(station);
        sensor.setParameterName(sensorRef.parameter().name());
        sensor.setParameterUnits(sensorRef.parameter().units());
        sensor.setParameterDisplayName(sensorRef.parameter().displayName());
        sensor.setStatus(stationIsLive ? SensorStatus.ACTIVE : SensorStatus.INACTIVE);

        sensorRepository.save(sensor);
    }
}
