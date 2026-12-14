package io.github.tar0kan.dachairquality.api;

import io.github.tar0kan.dachairquality.api.dto.ReadingDto;
import io.github.tar0kan.dachairquality.domain.Sensor;
import io.github.tar0kan.dachairquality.repository.ReadingRepository;
import io.github.tar0kan.dachairquality.repository.SensorRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@RestController
public class ReadingController {

    private final SensorRepository sensorRepository;
    private final ReadingRepository readingRepository;

    public ReadingController(SensorRepository sensorRepository, ReadingRepository readingRepository) {
        this.sensorRepository = sensorRepository;
        this.readingRepository = readingRepository;
    }

    /**
     * Raw time series for one sensor (identified by our internal id, from GET /api/stations).
     * Example: GET /api/sensors/42/readings?from=2026-12-01T00:00:00Z&to=2026-12-09T00:00:00Z
     * Defaults to the last 24 hours if from/to are omitted.
     */
    @GetMapping("/api/sensors/{sensorId}/readings")
    public List<ReadingDto> getReadings(@PathVariable Long sensorId,
                                         @RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to) {
        Sensor sensor = sensorRepository.findById(sensorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown sensor id " + sensorId));

        Instant toInstant = to != null ? parseInstant(to) : Instant.now();
        Instant fromInstant = from != null ? parseInstant(from) : toInstant.minus(Duration.ofHours(24));

        return readingRepository
                .findBySensorIdAndMeasuredFromBetweenOrderByMeasuredFromAsc(sensor.getId(), fromInstant, toInstant)
                .stream()
                .map(r -> new ReadingDto(r.getMeasuredFrom(), r.getMeasuredTo(), r.getValue()))
                .toList();
    }

    private Instant parseInstant(String value) {
        try {
            return Instant.parse(value);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Invalid timestamp '%s' - expected ISO-8601, e.g. 2026-12-09T00:00:00Z".formatted(value));
        }
    }
}
