package io.github.tar0kan.dachairquality.repository;

import io.github.tar0kan.dachairquality.client.dto.OpenAqMeasurement;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

/**
 * Bulk-inserts measurements with ON CONFLICT (sensor_id, measured_from) DO NOTHING.
 * This is what actually makes re-running (or overlapping) ingestion windows safe: a
 * re-ingested row is silently skipped instead of erroring the whole batch or duplicating.
 */
@Component
public class ReadingBatchWriter {

    private static final String INSERT_SQL = """
            INSERT INTO readings (sensor_id, measured_from, measured_to, value, ingested_at)
            VALUES (?, ?, ?, ?, now())
            ON CONFLICT (sensor_id, measured_from) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;

    public ReadingBatchWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * @return number of rows actually inserted (excludes ones skipped as duplicates)
     */
    public int insertAll(Long sensorId, List<OpenAqMeasurement> measurements) {
        if (measurements.isEmpty()) {
            return 0;
        }
        int[] results = jdbcTemplate.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                OpenAqMeasurement measurement = measurements.get(i);
                ps.setLong(1, sensorId);
                ps.setTimestamp(2, Timestamp.from(measurement.period().datetimeFrom().utc()));
                ps.setTimestamp(3, Timestamp.from(measurement.period().datetimeTo().utc()));
                ps.setDouble(4, measurement.value());
            }

            @Override
            public int getBatchSize() {
                return measurements.size();
            }
        });
        return countInserted(results);
    }

    /**
     * @return number of rows actually inserted (excludes ones skipped as duplicates)
     */
    public int insertRows(List<ReadingRow> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        int[] results = jdbcTemplate.batchUpdate(INSERT_SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ReadingRow row = rows.get(i);
                ps.setLong(1, row.sensorId());
                ps.setTimestamp(2, Timestamp.from(row.measuredFrom()));
                ps.setTimestamp(3, Timestamp.from(row.measuredTo()));
                ps.setDouble(4, row.value());
            }

            @Override
            public int getBatchSize() {
                return rows.size();
            }
        });
        return countInserted(results);
    }

    private static int countInserted(int[] batchResults) {
        int inserted = 0;
        for (int result : batchResults) {
            // Postgres' JDBC driver returns 1 for an actual insert and 0 when
            // ON CONFLICT DO NOTHING skipped the row.
            if (result > 0) {
                inserted++;
            }
        }
        return inserted;
    }
}
