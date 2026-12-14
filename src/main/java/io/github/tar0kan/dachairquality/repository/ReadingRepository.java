package io.github.tar0kan.dachairquality.repository;

import io.github.tar0kan.dachairquality.domain.Reading;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface ReadingRepository extends JpaRepository<Reading, Long> {

    List<Reading> findBySensorIdOrderByMeasuredFromDesc(Long sensorId, Pageable pageable);

    List<Reading> findBySensorIdAndMeasuredFromBetweenOrderByMeasuredFromAsc(
            Long sensorId, Instant from, Instant to);

    /**
     * One row per sensor: its most recent reading. Powers the map/"latest conditions" view
     * without an N+1 query per station. DISTINCT ON is Postgres-specific - acceptable here
     * since we're not targeting multi-database portability for this project. Returned as a
     * flat projection (not the Reading entity) so the station/sensor info is available
     * without needing an open Hibernate session afterward to resolve lazy associations.
     */
    @Query(value = """
            SELECT DISTINCT ON (r.sensor_id)
                   s.station_id        AS station_id,
                   r.sensor_id         AS sensor_id,
                   s.parameter_name    AS parameter_name,
                   s.parameter_units   AS parameter_units,
                   r.value             AS value,
                   r.measured_to       AS measured_to
            FROM readings r
            JOIN sensors s ON s.id = r.sensor_id
            WHERE s.station_id IN (:stationIds)
            ORDER BY r.sensor_id, r.measured_from DESC
            """, nativeQuery = true)
    List<LatestReadingProjection> findLatestReadingPerSensorForStations(@Param("stationIds") List<Long> stationIds);
}
