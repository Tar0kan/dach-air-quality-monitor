package io.github.tar0kan.dachairquality.ingestion;

import io.github.tar0kan.dachairquality.config.IngestionProperties;
import io.github.tar0kan.dachairquality.repository.StationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Runs a station sync on startup instead of waiting for the daily cron, in two cases:
 * <ul>
 *   <li>the stations table is empty, so a fresh {@code docker compose up} gets real data
 *       immediately rather than an empty map;</li>
 *   <li>{@code ingestion.sync-stations-on-startup} is set, which forces a refresh of an
 *       already-populated catalog - useful after changing how sensors are classified,
 *       since staleness is only re-evaluated during a sync.</li>
 * </ul>
 * Reading ingestion still waits for its own scheduled initial delay; it needs sensors
 * populated first, which this guarantees for both cases above.
 */
@Component
public class StartupSyncRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupSyncRunner.class);

    private final StationRepository stationRepository;
    private final StationSyncService stationSyncService;
    private final IngestionProperties ingestionProperties;

    public StartupSyncRunner(StationRepository stationRepository,
                              StationSyncService stationSyncService,
                              IngestionProperties ingestionProperties) {
        this.stationRepository = stationRepository;
        this.stationSyncService = stationSyncService;
        this.ingestionProperties = ingestionProperties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (stationRepository.count() == 0) {
            log.info("Stations table is empty - running station sync now instead of waiting for the daily cron");
        } else if (ingestionProperties.syncStationsOnStartup()) {
            log.info("ingestion.sync-stations-on-startup is set - refreshing the station catalog now");
        } else {
            return;
        }
        stationSyncService.syncAllCountries();
    }
}
