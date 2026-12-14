# DACH Air Quality Monitor

Ingests live air-quality data for Germany, Austria and Switzerland from the
[OpenAQ](https://openaq.org) v3 API, stores it in Postgres, and serves it through
a REST API and a small Leaflet map.

![PM2.5 across the DACH region, with a station popup open](docs/screenshots/map-pm25.png)

*Live PM2.5 across Germany, Austria and Switzerland. Each circle is one station's most recent
reading; the panel bottom-left names the source and the age of the data on screen. The popup
shows every parameter that station reports - note that temperature and humidity are labelled
uncorrected, because they come from a sensor inside the device housing.*

## Why this project exists

A portfolio-sized demonstration of:
- A Java/Spring Boot backend with a real external API integration (not a toy CRUD app)
- Containers: Docker Compose for local dev, Kubernetes manifests for deployment
- Data-engineering concerns that are easy to get wrong: idempotent ingestion, watermarks,
  overlapping re-fetch windows for late-arriving data, and distinguishing reference-grade
  government monitors from low-cost citizen sensors
- **Designing around a rate-limited upstream.** Most of the interesting work here wasn't
  the CRUD - it was discovering that the obvious ingestion design could not finish a pass
  within its own schedule, and restructuring around an endpoint that returns a whole
  station per request
- **Taking upstream data quality seriously.** Most DACH stations in OpenAQ are dead;
  temperature from low-cost PM sensors measures the inside of the device. Both are handled
  explicitly rather than passed through to the user as if they were clean

## Architecture

```
                         OpenAQ v3 API
                               |
     +-------------------------+-------------------------+
     | (daily 03:00)           | (every 30 min)          | (nightly 04:00)
     v                         v                         v
StationSyncService    ReadingIngestionService    ReadingIngestionService
  /v3/locations        .ingestLatest...()         .ingestAllActiveSensors()
                       /v3/locations/{id}/latest  /v3/sensors/{id}/measurements
     |                         |                         |
     v                         +------------+------------+
 stations / sensors                         v
     tables                           readings table  <-- unique (sensor_id, measured_from)
     |                                      |
     +------------------+-------------------+
                        v
          REST API (/api/stations, /api/sensors/{id}/readings)
                        v
          Leaflet map (src/main/resources/static/index.html)
```

### Two ingestion paths, on purpose

OpenAQ's free tier allows roughly one request per second. The DACH region has ~950
locations and ~5,900 sensors, so polling *per sensor* takes about two hours per pass -
longer than the refresh interval, which means runs would pile up and the map would never
go green. Measured, not assumed; that was the original design and it never completed a pass.

So the frequent job uses `/v3/locations/{id}/latest`, which returns the newest value for
**every sensor at a location in one request**. A station with six sensors costs one call
instead of six, and a full pass over the live stations finishes in minutes.

That endpoint only ever returns the *latest* value, though, so an outage leaves a hole
rather than being backfilled. The per-sensor `/measurements` endpoint does return a full
window, so it stays on as a nightly gap-filler driven by each sensor's `last_measured_to`
watermark. Each path does the thing it is actually good at.

### Not every station is alive

OpenAQ never drops a location that goes quiet - sampling DACH stations turns up ones whose
newest reading is from 2016 and 2024, sitting alongside stations reporting hourly. Roughly
60% of them are stale. Since sensors were ingested in id order and the dead ones carry the
lowest ids, the original job spent its entire rate-limit budget on stations that could
never return data before reaching a live one.

`StationSyncService` now reads the `datetimeLast` that OpenAQ already returns on every
location and parks anything older than `ingestion.max-station-staleness` as `INACTIVE`.
Status is recomputed on every sync rather than set once, so a station that starts reporting
again re-activates itself with no manual intervention.

Three tables model the domain (`db/migration/V1__init_schema.sql`):
- `stations` - one row per OpenAQ "location" (a physical monitoring site)
- `sensors` - one row per (station, pollutant) pair; carries the ingestion watermark
  (`last_measured_to`)
- `readings` - one row per (sensor, measurement window); the unique constraint on
  `(sensor_id, measured_from)` plus `ON CONFLICT DO NOTHING` in `ReadingBatchWriter`
  is what makes re-ingestion safe

Every `ingestion_runs` row logs one scheduled job execution (type, scope, status,
records processed, error) for basic observability without needing a separate
metrics stack.

## Known limitations / things I'd flag in an interview

- **Latest-value readings have no real period.** `/latest` reports a point-in-time value
  and no interval, so those rows are stored with `measured_from == measured_to` rather than
  inventing a window. The nightly backfill records true `[from, to)` periods. Honest, but it
  does mean two row shapes in one table - a `source` column would be the clean fix.
- **Rate-limit handling is deliberate but not exhaustive.** A fixed delay
  (`ingestion.request-delay`) paces every call, and a 429 triggers one retry honoring
  OpenAQ's `x-ratelimit-reset` (it does *not* send the standard `Retry-After`). Anything
  still failing is skipped for the run and picked up next time - no exponential backoff or
  dead-letter log.
- **A hard client-side timeout, because the framework's didn't hold.** Request timeouts
  configured on `JdkClientHttpRequestFactory` did not reliably abort a hung request - a
  thread dump caught one parked for 559 seconds against a 30-second read timeout
  ([spring-framework#31911](https://github.com/spring-projects/spring-framework/issues/31911)
  covers this). `OpenAqClient` therefore enforces its own ceiling by running each call on a
  worker thread and abandoning the wait. The worker can linger, since `java.net.http` won't
  reliably honor interruption on a stuck socket read, but the ingestion thread is freed.
- **Watermark growth for quiet sensors.** A sensor with no data keeps widening its backfill
  window instead of advancing. Staleness filtering caps the damage at the station level;
  per-sensor `INACTIVE` after N empty runs would close it properly.
- **Temperature and humidity are not mapped.** They come from the PM hardware's onboard
  sensor, which sits inside the housing next to the electronics and reads several degrees
  warm; PurpleAir corrects by 8 °F on their own map but not in the data feed, so OpenAQ
  serves the raw value. They stay visible in station details, labelled as uncorrected, but
  colouring a map with them would imply a precision they don't have.
- **The "CH" (Switzerland) country filter is geographically loose** - OpenAQ tags
  some German/Austrian border stations as CH. Coordinates are correct, so the map
  is unaffected; a "stations per country" stat in a UI should be computed from
  geometry, not the `country` field, if that ever matters.
- **No authentication on the API.** Read-only public data, so it was a deliberate omission
  rather than an oversight - but it is an omission.

## Running locally

```bash
cp .env.example .env     # fill in your OpenAQ API key (free: https://explore.openaq.org/register)
docker compose up --build
```

Then open http://localhost:8081 for the map, or query the API directly:

```bash
curl "http://localhost:8081/api/stations?country=DE"
curl "http://localhost:8081/api/sensors/1/readings?from=2026-12-01T00:00:00Z&to=2026-12-09T00:00:00Z"
```

The app listens on 8080 inside the container; Compose publishes it on **8081** to avoid a
port clash on the dev machine (see `docker-compose.yml`). Change the left-hand side of that
mapping if you'd rather have 8080.

On first startup with an empty database, the app runs a station sync immediately (see
`StartupSyncRunner`) instead of waiting for the daily 03:00 cron, so you get real stations
right away. The first reading-ingestion run follows about a minute later.

To force a catalog refresh against an **already-populated** database - necessary after
changing staleness rules, since sensor status is only recomputed during a sync:

```bash
INGESTION_SYNC_STATIONS_ON_STARTUP=true docker compose up
```

### Ingestion configuration

All under the `ingestion` key in `application.yml`, overridable by environment variable:

| Property | Default | What it does |
| --- | --- | --- |
| `request-delay` | `1100ms` | Pause between OpenAQ calls; just under their ~1 req/sec limit |
| `max-station-staleness` | `7d` | Stations quiet longer than this are parked `INACTIVE` |
| `overlap` | `2h` | How far back the backfill re-fetches, to catch late-arriving data |
| `initial-backfill` | `24h` | Window for a sensor's first backfill, before it has a watermark |
| `reading-ingestion-fixed-rate-ms` | `1800000` | Latest-value refresh interval (30 min) |
| `station-sync-cron` | `0 0 3 * * *` | Daily station/sensor catalog refresh |
| `backfill-cron` | `0 0 4 * * *` | Nightly per-sensor gap fill |
| `sync-stations-on-startup` | `false` | Force a catalog refresh at boot |

Tighten `max-station-staleness` to `24h` if you only want stations reporting hourly; the
map's **Newest / Oldest** panel is the quickest way to see whether the current threshold is
letting through stations that are technically recent but not actually live.

## The map

A single static page (`src/main/resources/static/index.html`) - Leaflet, no build step, no
framework. One circle per station, coloured by the selected pollutant.

- The pollutant list is built from what the data actually contains, so a pollutant OpenAQ
  starts serving appears on its own rather than needing a code change.
- PM2.5, PM10, NO₂, O₃ and SO₂ use fixed bands loosely based on EU/WHO guidance, labelled
  as a simplified scale and explicitly **not** an official AQI - a real index combines
  several pollutants over fixed averaging periods rather than colouring one latest value.
- CO, NO and the particle counts have no comparable published thresholds, so they get bands
  derived from the spread of what is currently reporting, labelled as relative.
- Stations not reporting the selected pollutant shrink and fade instead of showing as solid
  grey, which otherwise buried the live ones.
- A provenance panel names OpenAQ as the source and shows the **newest** and **oldest**
  reading timestamps for the current selection - because each circle is a different
  station's own latest value, that spread is what tells you how fresh the picture really is.
- Only readings from the **last 6 hours** get a colour. A station that stops reporting keeps
  its final value as "latest" forever, so without this the map would paint two-year-old
  readings as current air quality - which it did, until a screenshot caught PM10 showing
  data from March 2024 in confident green and orange. Stale stations now render grey, with
  the real value and timestamp still one click away in the popup.

| Relative scales | Honest about missing data |
| --- | --- |
| ![PM1 with a relative colour scale](docs/screenshots/map-pm1-relative-scale.png) | ![PM10 with no current data](docs/screenshots/map-pm10-no-current-data.png) |
| PM1 has no published health thresholds, so its bands are quintiles of what is currently reporting, labelled as relative rather than dressed up as safety categories. | When nothing has reported within the freshness window, the map says so rather than showing stale values. The dropdown marks the parameter "no current data". |

### A note on what OpenAQ actually carries for DACH

The catalog holds ~5,900 sensors across 1,349 stations, including 849 NO₂, 601 O₃, 320 SO₂
and 187 CO. Almost none of them are reporting. The stations still delivering data are
low-cost PM networks (AirGradient and similar), which measure particulates and nothing else;
the reference-grade government stations that cover gas-phase pollutants last reported in
late November. So the live map is PM-only, not by design but because that is what is
arriving. The app surfaces that honestly rather than implying coverage it doesn't have.

## Running tests

```bash
mvn test
```

The integration test (`ReadingBatchWriterIdempotencyTest`) uses Testcontainers to
spin up a real Postgres and proves the core idempotency guarantee: inserting the
same measurement twice only ever produces one row. Requires Docker.

## Kubernetes

Manifests in `k8s/` are a minimal but real deployment: a `StatefulSet` for
Postgres, a `Deployment` + `Service` for the app, liveness/readiness probes wired
to Spring Actuator, and config/secrets split via `ConfigMap`/`Secret`.

```bash
docker build -t dach-air-quality-monitor:latest .
cp k8s/secret-example.yaml k8s/secret.yaml   # fill in real values, this file is gitignored
kubectl apply -f k8s/configmap.yaml -f k8s/secret.yaml -f k8s/postgres.yaml -f k8s/app.yaml
```

## Tech stack

Java 21, Spring Boot 3.3 (Web, Data JPA, Actuator, Validation), Flyway, PostgreSQL,
Testcontainers + JUnit 5, Docker / Docker Compose, Kubernetes, Leaflet.js.
