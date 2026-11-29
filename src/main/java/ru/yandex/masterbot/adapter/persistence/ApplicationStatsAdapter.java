package ru.yandex.masterbot.adapter.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.port.ApplicationStatsQuery;

@Repository
public class ApplicationStatsAdapter implements ApplicationStatsQuery {

  private final JdbcClient jdbc;

  public ApplicationStatsAdapter(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Stats read(Instant asOf) {
    Map<String, Long> byStatus = new LinkedHashMap<>();
    for (ApplicationStatus status : ApplicationStatus.values()) {
      byStatus.put(status.name(), 0L);
    }
    Map<String, Long> bySource = new LinkedHashMap<>();
    jdbc.sql(
            """
            SELECT status, source, count(*) AS total
            FROM applications
            GROUP BY status, source
            ORDER BY status, source
            """)
        .query(rs -> {
          long count = rs.getLong("total");
          byStatus.merge(rs.getString("status"), count, Long::sum);
          bySource.merge(rs.getString("source"), count, Long::sum);
        });

    return jdbc.sql(
            """
            WITH first_decisions AS (
              SELECT a.id, EXTRACT(EPOCH FROM (MIN(h.created_at) - a.created_at)) AS seconds
              FROM applications a
              JOIN application_status_history h ON h.application_id = a.id
              WHERE h.new_status IN ('ACCEPTED', 'REJECTED')
                AND h.created_at >= a.created_at AND h.created_at <= :asOf
              GROUP BY a.id, a.created_at
            )
            SELECT count(*) FILTER (WHERE created_at BETWEEN :since7 AND :asOf) AS last7,
                   count(*) FILTER (WHERE created_at BETWEEN :since30 AND :asOf) AS last30,
                   (SELECT round(percentile_cont(0.5) WITHIN GROUP (ORDER BY seconds))::bigint
                      FROM first_decisions) AS median_seconds
            FROM applications
            """)
        .param("asOf", asOf.atOffset(ZoneOffset.UTC))
        .param("since7", asOf.minus(7, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC))
        .param("since30", asOf.minus(30, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC))
        .query((rs, row) ->
            new Stats(
                byStatus,
                bySource,
                rs.getLong("last7"),
                rs.getLong("last30"),
                rs.getObject("median_seconds", Long.class)))
        .single();
  }
}
