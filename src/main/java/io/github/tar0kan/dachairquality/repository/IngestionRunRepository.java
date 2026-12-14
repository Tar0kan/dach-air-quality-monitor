package io.github.tar0kan.dachairquality.repository;

import io.github.tar0kan.dachairquality.domain.IngestionRun;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IngestionRunRepository extends JpaRepository<IngestionRun, Long> {
}
