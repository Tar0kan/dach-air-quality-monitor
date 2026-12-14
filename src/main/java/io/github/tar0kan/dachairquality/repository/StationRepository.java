package io.github.tar0kan.dachairquality.repository;

import io.github.tar0kan.dachairquality.domain.Station;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StationRepository extends JpaRepository<Station, Long> {

    Optional<Station> findByOpenAqLocationId(Long openAqLocationId);

    List<Station> findByCountryCode(String countryCode);
}
