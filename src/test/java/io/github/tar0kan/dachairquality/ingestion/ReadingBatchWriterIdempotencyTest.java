package io.github.tar0kan.dachairquality.ingestion;

import io.github.tar0kan.dachairquality.client.dto.OpenAqDateTime;
import io.github.tar0kan.dachairquality.client.dto.OpenAqMeasurement;
import io.github.tar0kan.dachairquality.client.dto.OpenAqParameter;
import io.github.tar0kan.dachairquality.client.dto.OpenAqPeriod;
import io.github.tar0kan.dachairquality.domain.Sensor;
import io.github.tar0kan.dachairquality.domain.SensorStatus;
import io.github.tar0kan.dachairquality.domain.Station;
import io.github.tar0kan.dachairquality.repository.ReadingBatchWriter;
import io.github.tar0kan.dachairquality.repository.ReadingRepository;
import io.github.tar0kan.dachairquality.repository.SensorRepository;
import io.github.tar0kan.dachairquality.repository.StationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the one thing the whole ingestion design hinges on: re-ingesting the same
 * [datetime_from, datetime_to) window twice (which WILL happen, by design, because of
 * the overlap window in ReadingIngestionService) does not create duplicate rows.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class ReadingBatchWriterIdempotencyTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);

        // Context startup requires an OpenAQ key, since OpenAqProperties is @Validated.
        // This test never calls OpenAQ - it drives the batch writer directly - so a
        // placeholder is enough, and it keeps "mvn verify" green for anyone who clones
        // the repo without having registered for a key.
        registry.add("openaq.api-key", () -> "test-key-unused");
    }

    @Autowired
    StationRepository stationRepository;
    @Autowired
    SensorRepository sensorRepository;
    @Autowired
    ReadingRepository readingRepository;
    @Autowired
    ReadingBatchWriter readingBatchWriter;

    @Test
    void reingestingTheSameWindowDoesNotDuplicateRows() {
        Station station = new Station();
        station.setOpenAqLocationId(999001L);
        station.setName("Test Station");
        station.setCountryCode("DE");
        station.setLatitude(48.0);
        station.setLongitude(11.0);
        station = stationRepository.save(station);

        Sensor sensor = new Sensor();
        sensor.setOpenAqSensorId(999002L);
        sensor.setStation(station);
        sensor.setParameterName("pm25");
        sensor.setParameterUnits("µg/m³");
        sensor.setStatus(SensorStatus.ACTIVE);
        sensor = sensorRepository.save(sensor);

        OpenAqMeasurement measurement = measurementAt(Instant.parse("2026-11-20T00:00:00Z"), 12.3);

        int firstInsert = readingBatchWriter.insertAll(sensor.getId(), List.of(measurement));
        int secondInsert = readingBatchWriter.insertAll(sensor.getId(), List.of(measurement));

        assertThat(firstInsert).isEqualTo(1);
        assertThat(secondInsert).isEqualTo(0); // same (sensor_id, measured_from) - must be skipped
        assertThat(readingRepository.count()).isEqualTo(1);
    }

    private OpenAqMeasurement measurementAt(Instant from, double value) {
        OpenAqDateTime fromDt = new OpenAqDateTime(from, from.toString());
        OpenAqDateTime toDt = new OpenAqDateTime(from.plusSeconds(3600), from.plusSeconds(3600).toString());
        OpenAqPeriod period = new OpenAqPeriod("raw", "01:00:00", fromDt, toDt);
        OpenAqParameter parameter = new OpenAqParameter(2, "pm25", "µg/m³", "PM2.5");
        return new OpenAqMeasurement(value, parameter, period);
    }
}
