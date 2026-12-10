package ru.yandex.masterbot.adapter.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.port.ApplicationListQuery;
import ru.yandex.masterbot.port.ApplicationListQuery.Filter;
import ru.yandex.masterbot.port.ApplicationListQuery.Item;

/** PostgreSQL-реализация административного списка заявок. */
@Repository
public class ApplicationListQueryAdapter implements ApplicationListQuery {

  private final JdbcClient jdbc;

  public ApplicationListQueryAdapter(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public List<Item> find(
      Filter filter, Instant cursorCreatedAt, java.util.UUID cursorId, int fetchLimit) {

    StringBuilder sql =
        new StringBuilder(
            """
            SELECT a.id,
                   a.number,
                   a.project_name AS title,
                   a.source,
                   a.status,
                   a.requester_name,
                   a.created_at
            FROM applications a
            WHERE 1 = 1
            """);

    List<Parameter> parameters = new ArrayList<>();

    if (filter.status() != null) {
      sql.append(" AND a.status = :status");
      parameters.add(new Parameter("status", filter.status()));
    }

    if (filter.source() != null) {
      sql.append(" AND a.source = :source");
      parameters.add(new Parameter("source", filter.source()));
    }

    if (filter.createdFrom() != null) {
      sql.append(" AND a.created_at >= :createdFrom");
      parameters.add(new Parameter("createdFrom", filter.createdFrom().atOffset(ZoneOffset.UTC)));
    }

    if (filter.createdTo() != null) {
      sql.append(" AND a.created_at <= :createdTo");
      parameters.add(new Parameter("createdTo", filter.createdTo().atOffset(ZoneOffset.UTC)));
    }

    if (filter.query() != null) {
      sql.append(" AND POSITION(LOWER(:query) IN LOWER(a.project_name)) > 0");
      parameters.add(new Parameter("query", filter.query()));
    }

    if (filter.recommendation() != null) {
      sql.append(
          """
           AND EXISTS (
             SELECT 1
             FROM (
               SELECT er.result_payload ->> 'recommendation' AS recommendation
               FROM evaluation_results er
               JOIN evaluation_jobs ej ON ej.id = er.job_id
               WHERE ej.application_id = a.id
                 AND ej.status = 'COMPLETED'
                 AND er.result_payload ->> 'status' = 'DONE'
               ORDER BY er.created_at DESC, ej.created_at DESC, ej.id DESC
               LIMIT 1
             ) latest
             WHERE latest.recommendation = :recommendation
           )
          """);
      parameters.add(new Parameter("recommendation", filter.recommendation()));
    }

    if (cursorCreatedAt != null && cursorId != null) {
      sql.append(" AND (a.created_at, a.id) < (:cursorCreatedAt, :cursorId)");
      parameters.add(new Parameter("cursorCreatedAt", cursorCreatedAt.atOffset(ZoneOffset.UTC)));
      parameters.add(new Parameter("cursorId", cursorId));
    }

    sql.append(" ORDER BY a.created_at DESC, a.id DESC LIMIT :fetchLimit");
    parameters.add(new Parameter("fetchLimit", fetchLimit));

    JdbcClient.StatementSpec statement = jdbc.sql(sql.toString());
    for (Parameter parameter : parameters) {
      statement = statement.param(parameter.name(), parameter.value());
    }

    return statement
        .query((rs, rowNum) ->
            new Item(
                rs.getObject("id", java.util.UUID.class),
                rs.getLong("number"),
                rs.getString("title"),
                rs.getString("source"),
                rs.getString("status"),
                rs.getString("requester_name"),
                rs.getTimestamp("created_at").toInstant()))
        .list();
  }

  private record Parameter(String name, Object value) {}
}
