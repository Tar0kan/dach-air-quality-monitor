package io.github.tar0kan.dachairquality.repository;

import io.github.tar0kan.dachairquality.domain.Sensor;
import io.github.tar0kan.dachairquality.domain.SensorStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SensorRepository extends JpaRepository<Sensor, Long> {
    Optional<Sensor> findByOpenAqSensorId(Long openAqSensorId);
    List<Sensor> findByStatus(SensorStatus status);

    @Query("SELECT DISTINCT s.station.openAqLocationId FROM Sensor s WHERE s.status = :status")
    List<Long> findDistinctOpenAqLocationIdsByStatus(@Param("status") SensorStatus status);
}
