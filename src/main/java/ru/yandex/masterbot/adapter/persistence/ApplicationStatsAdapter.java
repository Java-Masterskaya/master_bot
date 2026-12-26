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

    Map<String, Long> byRecommendation = new LinkedHashMap<>();
    jdbc.sql(
            """
            SELECT recommendation, count(*) AS total
            FROM (
              SELECT DISTINCT ON (ej.application_id)
                     er.result_payload ->> 'recommendation' AS recommendation
              FROM evaluation_results er
              JOIN evaluation_jobs ej ON ej.id = er.job_id
              WHERE ej.status = 'COMPLETED'
              ORDER BY ej.application_id, er.created_at DESC, ej.created_at DESC, ej.id DESC
            ) latest
            WHERE recommendation IS NOT NULL
            GROUP BY recommendation
            ORDER BY recommendation
            """)
        .query(rs -> {
          byRecommendation.put(rs.getString("recommendation"), rs.getLong("total"));
        });

    long totalTokens =
        jdbc.sql(
                """
                SELECT COALESCE(SUM(tokens.value::text::numeric), 0)
                FROM evaluation_results er
                CROSS JOIN LATERAL (VALUES
                  (er.result_payload #> '{usage,promptTokens}'),
                  (er.result_payload #> '{usage,completionTokens}')) AS tokens(value)
                WHERE jsonb_typeof(tokens.value) = 'number'
                """)
            .query(Long.class)
            .single();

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
                rs.getObject("median_seconds", Long.class),
                byRecommendation,
                totalTokens))
        .single();
  }
}
