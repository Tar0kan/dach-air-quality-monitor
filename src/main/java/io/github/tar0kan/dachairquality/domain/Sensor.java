package io.github.tar0kan.dachairquality.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "sensors")
@Getter
@Setter
@NoArgsConstructor
public class Sensor {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "openaq_sensor_id", nullable = false, unique = true)
    private Long openAqSensorId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "station_id", nullable = false)
    private Station station;

    @Column(name = "parameter_name", nullable = false)
    private String parameterName;

    @Column(name = "parameter_units", nullable = false)
    private String parameterUnits;

    @Column(name = "parameter_display_name")
    private String parameterDisplayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SensorStatus status = SensorStatus.ACTIVE;

    /**
     * Watermark: the end of the last measurement window successfully ingested
     * for this sensor. The next ingestion run uses this as datetime_from.
     */
    @Column(name = "last_measured_to")
    private Instant lastMeasuredTo;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
