# DACH Air Quality Monitor

Ingests live air-quality data for Germany, Austria and Switzerland from the
[OpenAQ](https://openaq.org) v3 API into Postgres, and serves it through a REST API and a
Leaflet map.

![PM2.5 across the DACH region, with a station popup open](docs/screenshots/map-pm25.png)

**Stack:** Java 21, Spring Boot 3.3 (Web, Data JPA, Actuator, Validation), PostgreSQL 16,
Flyway, Testcontainers, Docker Compose, Kubernetes, Leaflet.

**Highlights**

- **Idempotent ingestion.** A unique constraint on `(sensor_id, measured_from)` plus `ON CONFLICT DO NOTHING` makes re-ingesting an overlapping window a no-op, verified by an integration test against a real Postgres in Testcontainers.
- **Designed around a rate limit.** OpenAQ allows ~1 request/second. Polling 5,856 sensors individually takes ~2 hours against a 30-minute refresh; switching to the per-location endpoint cuts a pass to ~314 requests and ~6 minutes.
- **Production-shaped deployment.** Multi-stage Docker build, Kubernetes manifests with liveness and readiness probes wired to Actuator, Flyway migrations, and config and secrets split across ConfigMap and Secret.

---

## Data model

Three tables (`src/main/resources/db/migration/V1__init_schema.sql`):

| Table | One row per | Notes |
| --- | --- | --- |
| `stations` | OpenAQ location | Coordinates, country, provider, low-cost flag |
| `sensors` | (station, parameter) | Holds the ingestion watermark `last_measured_to` |
| `readings` | (sensor, measurement window) | `UNIQUE (sensor_id, measured_from)` |

`ingestion_runs` records each scheduled job execution: type, scope, status, rows processed,
error. Re-ingestion is safe by construction - the unique constraint plus `ON CONFLICT DO
NOTHING` in `ReadingBatchWriter` makes a repeated window a no-op, which an integration test
asserts against a real Postgres.

## Ingestion

The DACH catalog holds **1,349 stations / 5,856 sensors**. OpenAQ's free tier allows roughly
**1 request per second** (300 per 5 minutes). That constraint determines the design.

| Job | Schedule | Endpoint | Cost |
| --- | --- | --- | --- |
| Station sync | daily 03:00 | `/v3/locations` | ~10 requests |
| Latest values | every 30 min | `/v3/locations/{id}/latest` | 1 per live station (~314) |
| Backfill | nightly 04:00 | `/v3/sensors/{id}/measurements` | 1 per active sensor |

**Why per-location for the frequent job.** `/latest` returns the newest value for every
sensor at a location in one response, so a six-sensor station costs one request instead of
six. Polling per sensor would take ~5,856 requests: about two hours against a 30-minute
refresh interval, so passes would overlap indefinitely. Per-location completes in ~6 minutes.

**Why the backfill still exists.** `/latest` only ever returns the current value, so an
outage leaves a hole. The per-sensor measurements endpoint returns a full window and fills
those gaps, driven by each sensor's watermark with a 2-hour overlap for late-arriving data.

**Stale stations are excluded.** OpenAQ retains locations that stopped reporting years ago;
in DACH roughly 60% are inactive, some last reporting in 2024. `StationSyncService` reads
the `datetimeLast` OpenAQ returns per location and parks anything older than
`ingestion.max-station-staleness` as `INACTIVE`. Status is recomputed every sync, so a
station that resumes re-activates itself. Current result: **314 live stations, 1,651 active
sensors**.

Failures are contained per unit of work: a station or sensor that errors is logged and
skipped for that run. A 429 triggers one retry honouring OpenAQ's `x-ratelimit-reset`
header (OpenAQ does not send `Retry-After`).

## The map

Single static page, no build step. One circle per station, coloured by the selected
parameter.

### Shown

- **PM2.5, PM10, NO₂, O₃, SO₂** - fixed bands loosely based on EU/WHO guidance. They are labelled as
  a simplified scale, not an official AQI (a real index combines pollutants over fixed
  averaging periods).
- **CO, NO, PM1 and other pollutants** - no comparable published thresholds, so bands are
  quintiles of what is currently reporting, labelled as a relative scale.
- The parameter list is built from the data. A pollutant OpenAQ begins serving appears
  without a code change.
- A provenance panel names the source and gives the **newest** and **oldest** reading
  timestamps for the current selection.

### Not shown

- **Readings older than 6 hours.** A station that stops reporting keeps its final value as
  "latest" indefinitely; colouring those would present 2024 data as current conditions.
  They render grey, with the real value and timestamp in the station popup.
- **Temperature, humidity and raw particle counts.** These come from the PM hardware's
  onboard sensor, inside the device housing next to the electronics, and read several
  degrees warm. PurpleAir applies an 8 °F correction on their own map but not in the data
  feed. They stay in the popup, labelled uncorrected, and off the colour scale.
- **NO₂, O₃, SO₂, CO in practice.** The catalog holds 849 NO₂, 601 O₃, 320 SO₂ and 187 CO
  sensors, but the stations still delivering data are low-cost PM networks; the
  reference-grade stations covering gas-phase pollutants stopped reporting upstream in late
  November. The map reflects what is arriving rather than implying coverage that is not.

| Relative scale (PM1) | No current data (PM10) |
| --- | --- |
| ![PM1 with a relative colour scale](docs/screenshots/map-pm1-relative-scale.png) | ![PM10 with no current data](docs/screenshots/map-pm10-no-current-data.png) |

## API

```
GET /api/stations?country=DE
GET /api/sensors/{id}/readings?from=&to=
GET /actuator/health
```

## Running locally

```bash
cp .env.example .env # add your own OpenAQ key from https://explore.openaq.org/register
docker compose up --build
```

Map at <http://localhost:8081>; the app listens on 8080 inside the container and Compose
publishes it on 8081.

On an empty database the station sync runs immediately rather than waiting for the cron;
the first reading ingestion follows a minute later. To force a catalog refresh against a
populated database:

```bash
INGESTION_SYNC_STATIONS_ON_STARTUP=true docker compose up
```

A missing `OPENAQ_API_KEY` fails startup with an explicit message rather than returning 401
on every request.

### Configuration

Under the `ingestion` key in `application.yml`, overridable by environment variable:

| Property | Default | Purpose |
| --- | --- | --- |
| `request-delay` | `1100ms` | Pacing between OpenAQ calls |
| `max-station-staleness` | `7d` | Stations quiet longer than this are parked `INACTIVE` |
| `overlap` | `2h` | Backfill re-fetch window for late data |
| `initial-backfill` | `24h` | First window for a sensor with no watermark |
| `reading-ingestion-fixed-rate-ms` | `1800000` | Latest-value refresh interval |
| `station-sync-cron` | `0 0 3 * * *` | Catalog refresh |
| `backfill-cron` | `0 0 4 * * *` | Per-sensor gap fill |
| `sync-stations-on-startup` | `false` | Force a catalog refresh at boot |

## Tests

```bash
mvn verify
```

`ReadingBatchWriterIdempotencyTest` starts a real Postgres via Testcontainers and asserts
that inserting the same measurement twice produces one row. Requires Docker.

## Kubernetes

`StatefulSet` for Postgres, `Deployment` + `Service` for the app, probes wired to Actuator,
config and secrets split across `ConfigMap`/`Secret`.

```bash
docker build -t dach-air-quality-monitor:latest .
cp k8s/secret-example.yaml k8s/secret.yaml   # gitignored
kubectl apply -f k8s/configmap.yaml -f k8s/secret.yaml -f k8s/postgres.yaml -f k8s/app.yaml
```

## Limitations

- `/latest` reports a point in time with no period, so those rows store
  `measured_from == measured_to` while backfilled rows carry true intervals. A `source`
  column would make the distinction explicit.
- Request timeouts configured on `JdkClientHttpRequestFactory` do not reliably abort a hung
  request ([spring-framework#31911](https://github.com/spring-projects/spring-framework/issues/31911)).
  `OpenAqClient` enforces its own ceiling on a worker thread; the worker can linger, since
  `java.net.http` does not honour interruption on a stuck socket read, but the ingestion
  thread is freed.
- A sensor with no data widens its backfill window each run instead of advancing. Station-level
  staleness filtering caps the cost; per-sensor deactivation after N empty runs would close it.
- Rate-limit handling is a fixed delay plus one retry — no exponential backoff, no dead-letter log.
- OpenAQ tags some German and Austrian border stations as `CH`. Coordinates are correct, so
  the map is unaffected, but per-country counts should come from geometry.
- No authentication on the API; the data is public and read-only.
