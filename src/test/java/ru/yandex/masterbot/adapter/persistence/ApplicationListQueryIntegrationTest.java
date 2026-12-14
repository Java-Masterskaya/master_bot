package ru.yandex.masterbot.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.admin.ApplicationListService;
import ru.yandex.masterbot.port.ApplicationListQuery;
import ru.yandex.masterbot.port.ApplicationListQuery.Filter;
import ru.yandex.masterbot.port.ApplicationListQuery.Item;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Transactional
class ApplicationListQueryIntegrationTest extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  @Autowired private ApplicationListQuery applicationListQuery;

  @Autowired private ApplicationListService applicationListService;

  @Test
  void filtersApplicationsByStatusSourceDatesAndProjectName() {
    final Instant from = Instant.parse("2026-11-01T00:00:00Z");
    final Instant to = Instant.parse("2026-11-30T23:59:59Z");

    final UUID matching = insert("LANDING", "NEW", "CRM dashboard", "2026-11-15T12:00:00Z");

    insert("TELEGRAM", "NEW", "CRM telegram", "2026-11-15T12:00:00Z");
    insert("LANDING", "IN_REVIEW", "CRM review", "2026-11-15T12:00:00Z");
    insert("LANDING", "NEW", "CRM outside period", "2026-12-01T12:00:00Z");
    insert("LANDING", "NEW", "Another project", "2026-11-15T12:00:00Z");

    Filter filter = new Filter("NEW", "LANDING", null, from, to, "crm");

    List<Item> result = applicationListQuery.find(filter, null, null, 20);

    assertThat(result).extracting(Item::id).containsExactly(matching);
  }

  @Test
  void sourceFilterIsCaseInsensitiveAndTrimsWhitespace() {
    String query = "source-normalization-" + UUID.randomUUID();

    UUID matching =
        insert("LANDING", "NEW", query + " project", Instant.parse("2026-11-15T12:00:00Z"));

    ApplicationListService.Page page =
        applicationListService.list(null, " landing ", null, null, null, query, null, 20);

    assertThat(page.items()).extracting(Item::id).containsExactly(matching);
  }

  @Test
  void recommendationUsesLatestSuccessfulDoneResultAndIgnoresLaterFailure() {
    UUID applicationId = insert("LANDING", "NEW", "Recommendation project", "2026-11-15T12:00:00Z");

    insertEvaluation(applicationId, "COMPLETED", "DONE", "accept", "2026-11-15T13:00:00Z");

    insertEvaluation(applicationId, "FAILED", "FAILED", null, "2026-11-15T14:00:00Z");

    Filter acceptFilter = new Filter(null, null, "accept", null, null, null);

    Filter rejectFilter = new Filter(null, null, "reject", null, null, null);

    List<Item> accepted = applicationListQuery.find(acceptFilter, null, null, 20);

    List<Item> rejected = applicationListQuery.find(rejectFilter, null, null, 20);

    assertThat(accepted).extracting(Item::id).containsExactly(applicationId);

    assertThat(rejected).isEmpty();
  }

  @Test
  void cursorPaginationDoesNotDuplicateOrSkipApplicationsWhenNewApplicationAppears() {
    Instant createdAt = Instant.parse("2026-11-15T12:00:00Z");
    String query = "cursor-" + UUID.randomUUID();

    UUID first = insert("LANDING", "NEW", query + " project one", createdAt);
    UUID second = insert("LANDING", "NEW", query + " project two", createdAt);
    UUID third = insert("LANDING", "NEW", query + " project three", createdAt);

    ApplicationListService.Page firstPage =
        applicationListService.list(null, null, null, null, null, query, null, 2);

    assertThat(firstPage.items()).hasSize(2);
    assertThat(firstPage.nextCursor()).isNotBlank();

    List<UUID> firstPageIds = firstPage.items().stream().map(Item::id).toList();

    UUID newlyCreated =
        insert("LANDING", "NEW", query + " new project", Instant.parse("2026-11-16T12:00:00Z"));

    ApplicationListService.Page secondPage =
        applicationListService.list(null, null, null, null, null, query, firstPage.nextCursor(), 2);

    List<UUID> secondPageIds = secondPage.items().stream().map(Item::id).toList();

    assertThat(secondPage.items()).hasSize(1);
    assertThat(secondPage.nextCursor()).isNull();

    assertThat(firstPageIds).doesNotContain(newlyCreated);
    assertThat(secondPageIds).doesNotContainAnyElementsOf(firstPageIds);

    assertThat(
            java.util.stream.Stream.concat(firstPageIds.stream(), secondPageIds.stream()).toList())
        .containsExactlyInAnyOrder(first, second, third);
  }

  @Test
  void queryUsesApplicationsStatusCreatedAtIdIndex() {
    jdbc.update(
        """
        INSERT INTO applications (
          source,
          status,
          project_name,
          customer_organization,
          product_description,
          expected_result_mvp,
          tech_stack_requirements,
          deadline_text,
          customer_contact,
          created_at
        )
        SELECT
          'LANDING',
          'NEW',
          'Index test project ' || g,
          'Example team',
          'Reporting dashboard for the example team.',
          'Reporting dashboard',
          'Java',
          'One month',
          'test@example.org',
          TIMESTAMPTZ '2026-11-30 12:00:00+00' - (g * INTERVAL '1 second')
        FROM generate_series(1, 12000) AS g
        """);

    jdbc.execute("ANALYZE applications");

    List<String> plan =
        jdbc.queryForList(
            """
            EXPLAIN (COSTS OFF)
            SELECT a.id,
                   a.number,
                   a.project_name AS title,
                   a.source,
                   a.status,
                   a.requester_name,
                   a.created_at
            FROM applications a
            WHERE a.status = ?
              AND (a.created_at, a.id) < (?, ?)
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT ?
            """,
            String.class,
            "NEW",
            Timestamp.from(Instant.parse("2026-12-01T00:00:00Z")),
            UUID.randomUUID(),
            21);

    assertThat(String.join("\n", plan)).contains("idx_applications_status_created_id");
  }

  private UUID insert(String source, String status, String projectName, String createdAt) {
    return insert(source, status, projectName, Instant.parse(createdAt));
  }

  private UUID insert(String source, String status, String projectName, Instant createdAt) {
    UUID id = UUID.randomUUID();

    jdbc.update(
        """
        INSERT INTO applications (
          id,
          source,
          status,
          created_at,
          project_name,
          customer_organization,
          product_description,
          expected_result_mvp,
          tech_stack_requirements,
          deadline_text,
          customer_contact
        )
        VALUES (
          ?, ?, ?, ?, ?, 'Example team',
          'Reporting dashboard for the example team.',
          'Reporting dashboard',
          'Java',
          'One month',
          'test@example.org'
        )
        """,
        id,
        source,
        status,
        Timestamp.from(createdAt),
        projectName);

    return id;
  }

  private void insertEvaluation(
      UUID applicationId,
      String jobStatus,
      String resultStatus,
      String recommendation,
      String createdAt) {

    UUID jobId = UUID.randomUUID();
    Timestamp timestamp = Timestamp.from(Instant.parse(createdAt));

    Timestamp completedAt = "COMPLETED".equals(jobStatus) ? timestamp : null;

    jdbc.update(
        """
        INSERT INTO evaluation_jobs (
          id,
          application_id,
          status,
          attempts,
          max_attempts,
          next_attempt_at,
          request_payload,
          created_at,
          updated_at,
          completed_at
        )
        VALUES (?, ?, ?, 1, 3, ?, '{}'::jsonb, ?, ?, ?)
        """,
        jobId,
        applicationId,
        jobStatus,
        timestamp,
        timestamp,
        timestamp,
        completedAt);

    jdbc.update(
        """
        INSERT INTO evaluation_results (
          job_id,
          result_payload,
          created_at
        )
        VALUES (
          ?,
          jsonb_build_object(
            'status', ?,
            'recommendation', ?::text
          ),
          ?
        )
        """,
        jobId,
        resultStatus,
        recommendation,
        timestamp);
  }
}
