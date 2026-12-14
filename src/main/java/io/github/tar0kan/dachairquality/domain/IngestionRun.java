package io.github.tar0kan.dachairquality.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "ingestion_runs")
@Getter
@Setter
@NoArgsConstructor
public class IngestionRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "job_type", nullable = false, length = 32)
    private IngestionJobType jobType;

    /** Free-text scope for this run, e.g. a country code or "all". Useful for debugging in logs/DB. */
    private String scope;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private IngestionRunStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "records_processed", nullable = false)
    private int recordsProcessed;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    public static IngestionRun start(IngestionJobType jobType, String scope) {
        IngestionRun run = new IngestionRun();
        run.setJobType(jobType);
        run.setScope(scope);
        run.setStatus(IngestionRunStatus.RUNNING);
        run.setStartedAt(Instant.now());
        return run;
    }

    public void complete(int recordsProcessed) {
        this.status = IngestionRunStatus.SUCCESS;
        this.recordsProcessed = recordsProcessed;
        this.finishedAt = Instant.now();
    }

    public void fail(String errorMessage) {
        this.status = IngestionRunStatus.FAILED;
        this.errorMessage = errorMessage;
        this.finishedAt = Instant.now();
    }
}
