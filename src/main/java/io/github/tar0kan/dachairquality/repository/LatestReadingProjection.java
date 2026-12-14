package io.github.tar0kan.dachairquality.repository;

import java.time.Instant;

/**
 * Flat projection for "latest reading per sensor"
 */
public interface LatestReadingProjection {
    Long getStationId();
    Long getSensorId();
    String getParameterName();
    String getParameterUnits();
    Double getValue();
    Instant getMeasuredTo();
}
