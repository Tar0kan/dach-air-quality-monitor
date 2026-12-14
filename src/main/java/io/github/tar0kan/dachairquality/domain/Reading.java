package io.github.tar0kan.dachairquality.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "readings", uniqueConstraints = @UniqueConstraint(
        name = "uq_readings_sensor_measured_from",
        columnNames = {"sensor_id", "measured_from"}))
@Getter
@Setter
@NoArgsConstructor
public class Reading {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sensor_id", nullable = false)
    private Sensor sensor;

    @Column(name = "measured_from", nullable = false)
    private Instant measuredFrom;

    @Column(name = "measured_to", nullable = false)
    private Instant measuredTo;

    @Column(nullable = false)
    private Double value;

    @Column(name = "ingested_at", nullable = false)
    private Instant ingestedAt;

    @PrePersist
    void onCreate() {
        this.ingestedAt = Instant.now();
    }
}
