package io.github.tar0kan.dachairquality.repository;

import java.time.Instant;

/**
 * Flat projection for "latest reading per sensor", selected with explicit joined columns
 * rather than mapped to the Reading entity - avoids relying on an open Hibernate session
 * to lazily resolve reading -> sensor -> station after the repository call returns.
 */
public interface LatestReadingProjection {
    Long getStationId();
    Long getSensorId();
    String getParameterName();
    String getParameterUnits();
    Double getValue();
    Instant getMeasuredTo();
}
