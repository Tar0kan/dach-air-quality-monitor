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

    /**
     * The OpenAQ location ids worth polling: one per station that still has at least one
     * sensor in the given status. Returning ids rather than entities keeps the latest-value
     * job free of lazy-loading concerns (open-in-view is off).
     */
    @Query("SELECT DISTINCT s.station.openAqLocationId FROM Sensor s WHERE s.status = :status")
    List<Long> findDistinctOpenAqLocationIdsByStatus(@Param("status") SensorStatus status);
}
