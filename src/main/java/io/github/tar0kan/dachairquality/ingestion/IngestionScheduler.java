package io.github.tar0kan.dachairquality.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class IngestionScheduler {

    private static final Logger log = LoggerFactory.getLogger(IngestionScheduler.class);

    private final StationSyncService stationSyncService;
    private final ReadingIngestionService readingIngestionService;

    public IngestionScheduler(StationSyncService stationSyncService,
                               ReadingIngestionService readingIngestionService) {
        this.stationSyncService = stationSyncService;
        this.readingIngestionService = readingIngestionService;
    }

    /** Refresh the station/sensor catalog once a day - it changes rarely. */
    @Scheduled(cron = "${ingestion.station-sync-cron}")
    public void runStationSync() {
        log.info("Starting scheduled station sync");
        stationSyncService.syncAllCountries();
    }

    /**
     * Pull fresh readings often - this is the data people actually want current. Uses the
     * per-location latest endpoint, so the cost is one request per station rather than per sensor.
     */
    @Scheduled(fixedRateString = "${ingestion.reading-ingestion-fixed-rate-ms}",
            initialDelayString = "${ingestion.reading-ingestion-initial-delay-ms}")
    public void runReadingIngestion() {
        log.info("Starting scheduled latest-value ingestion");
        readingIngestionService.ingestLatestForActiveStations();
    }

    /**
     * Overnight, walk sensors individually to fill any gaps the latest-value job left behind
     * (it only ever sees the newest value, so an outage would otherwise lose that window).
     */
    @Scheduled(cron = "${ingestion.backfill-cron}")
    public void runBackfill() {
        log.info("Starting scheduled per-sensor backfill");
        readingIngestionService.ingestAllActiveSensors();
    }
}
