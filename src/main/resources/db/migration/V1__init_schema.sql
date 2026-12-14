-- Stations: one row per OpenAQ "location" (a physical monitoring site)
CREATE TABLE stations (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    openaq_location_id  BIGINT NOT NULL,
    name                VARCHAR(255) NOT NULL,
    locality            VARCHAR(255),
    country_code        VARCHAR(2)  NOT NULL,
    latitude            DOUBLE PRECISION NOT NULL,
    longitude           DOUBLE PRECISION NOT NULL,
    timezone            VARCHAR(64),
    provider_name       VARCHAR(255),
    is_low_cost_sensor  BOOLEAN NOT NULL DEFAULT FALSE,
    is_mobile           BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_stations_openaq_location_id UNIQUE (openaq_location_id)
);

CREATE INDEX idx_stations_country_code ON stations (country_code);

-- Sensors: one row per OpenAQ "sensor" (one pollutant/parameter at one station)
CREATE TABLE sensors (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    openaq_sensor_id    BIGINT NOT NULL,
    station_id          BIGINT NOT NULL REFERENCES stations (id) ON DELETE CASCADE,
    parameter_name      VARCHAR(64) NOT NULL,
    parameter_units     VARCHAR(32) NOT NULL,
    parameter_display_name VARCHAR(128),
    status              VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    last_measured_to    TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_sensors_openaq_sensor_id UNIQUE (openaq_sensor_id)
);

CREATE INDEX idx_sensors_station_id ON sensors (station_id);
CREATE INDEX idx_sensors_parameter_name ON sensors (parameter_name);

-- Readings: one row per (sensor, time window) measurement
CREATE TABLE readings (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sensor_id       BIGINT NOT NULL REFERENCES sensors (id) ON DELETE CASCADE,
    measured_from   TIMESTAMPTZ NOT NULL,
    measured_to     TIMESTAMPTZ NOT NULL,
    value           DOUBLE PRECISION NOT NULL,
    ingested_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_readings_sensor_measured_from UNIQUE (sensor_id, measured_from)
);

CREATE INDEX idx_readings_sensor_measured_from ON readings (sensor_id, measured_from DESC);

-- Ingestion run log: one row per scheduled job execution, for observability
CREATE TABLE ingestion_runs (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_type            VARCHAR(32) NOT NULL,
    scope               VARCHAR(255),
    status              VARCHAR(16) NOT NULL,
    started_at          TIMESTAMPTZ NOT NULL,
    finished_at         TIMESTAMPTZ,
    records_processed   INTEGER NOT NULL DEFAULT 0,
    error_message        TEXT
);

CREATE INDEX idx_ingestion_runs_job_type_started_at ON ingestion_runs (job_type, started_at DESC);
