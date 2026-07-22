package com.garden.thermal.reading;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.garden.thermal.reading.dto.ReadingRequest;
import com.garden.thermal.reading.dto.ZoneStats;

/**
 * Writes/reads the high-volume time-series table directly with JDBC.
 * A hypertable partitions on the time column, so we avoid JPA's identity
 * assumptions and talk to it natively for maximum throughput.
 */
@Service
public class ReadingService {

    private final JdbcTemplate jdbc;
    private final JdbcClient jdbcClient;

    public ReadingService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.jdbcClient = JdbcClient.create(jdbc);
    }

    public void ingest(ReadingRequest req) {
        Instant when = req.time() != null ? req.time() : Instant.now();
        jdbc.update(
            "INSERT INTO surface_temperatures (time, zone_id, sensor_id, temperature) VALUES (?, ?, ?, ?)",
            Timestamp.from(when), req.zoneId(), req.sensorId(), req.temperature());
    }

    public void ingestBatch(List<ReadingRequest> batch) {
        jdbc.batchUpdate(
            "INSERT INTO surface_temperatures (time, zone_id, sensor_id, temperature) VALUES (?, ?, ?, ?)",
            batch.stream().map(r -> new Object[] {
                Timestamp.from(r.time() != null ? r.time() : Instant.now()),
                r.zoneId(), r.sensorId(), r.temperature()
            }).toList());
    }

    /**
     * Real-time analytics: daily avg/min/max plus a 7-bucket moving average,
     * computed with TimescaleDB time_bucket + a SQL window function.
     */
    public List<ZoneStats> dailyStats(long zoneId, int days) {
        return jdbcClient.sql("""
                SELECT bucket, zone_id, avg_temp, min_temp, max_temp,
                       avg(avg_temp) OVER (
                           ORDER BY bucket
                           ROWS BETWEEN 6 PRECEDING AND CURRENT ROW
                       ) AS moving_avg
                FROM (
                    SELECT time_bucket('1 day', time) AS bucket,
                           zone_id,
                           avg(temperature) AS avg_temp,
                           min(temperature) AS min_temp,
                           max(temperature) AS max_temp
                    FROM surface_temperatures
                    WHERE zone_id = :zoneId
                      AND time > now() - (:days * INTERVAL '1 day')
                    GROUP BY bucket, zone_id
                ) daily
                ORDER BY bucket
                """)
            .param("zoneId", zoneId)
            .param("days", days)
            .query((rs, rowNum) -> new ZoneStats(
                rs.getTimestamp("bucket").toInstant(),
                rs.getLong("zone_id"),
                rs.getDouble("avg_temp"),
                rs.getDouble("min_temp"),
                rs.getDouble("max_temp"),
                (Double) rs.getObject("moving_avg")))
            .list();
    }
}
