package ru.yandex.masterbot.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.port.ApplicationStatsQuery;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Transactional
@TestPropertySource(properties = "spring.datasource.hikari.pool-name=application-stats-test")
class ApplicationStatsIntegrationTest extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private ApplicationStatsQuery statsQuery;

  @BeforeEach
  void clearApplications() {
    jdbc.update("DELETE FROM applications");
  }

  @Test
  void aggregatesCountsWindowsAndFirstDecisionAcrossApplications() {
    UUID accepted = insert("LANDING", "ACCEPTED", "2026-11-22T12:00:00Z");
    transition(accepted, "IN_REVIEW", "2026-11-22T12:01:00Z");
    transition(accepted, "ACCEPTED", "2026-11-22T13:00:00Z");
    transition(accepted, "ACCEPTED", "2026-11-22T14:00:00Z");
    UUID rejected = insert("TELEGRAM", "REJECTED", "2026-10-30T12:00:00Z");
    transition(rejected, "REJECTED", "2026-10-30T15:00:00Z");
    insert("LANDING", "NEW", "2026-10-30T11:59:59Z");

    var stats = statsQuery.read(Instant.parse("2026-11-29T12:00:00Z"));
    assertThat(stats.byStatus())
        .containsEntry("NEW", 1L)
        .doesNotContainKey("IN_REVIEW")
        .containsEntry("ACCEPTED", 1L)
        .containsEntry("REJECTED", 1L);
    assertThat(stats.bySource()).containsEntry("LANDING", 2L).containsEntry("TELEGRAM", 1L);
    assertThat(stats.last7Days()).isEqualTo(1);
    assertThat(stats.last30Days()).isEqualTo(2);
    assertThat(stats.medianTimeToDecisionSeconds()).isEqualTo(7200L);
  }

  @Test
  void medianIsNullWhenThereAreNoDecisions() {
    assertThat(statsQuery.read(Instant.EPOCH).medianTimeToDecisionSeconds()).isNull();
  }

  @Test
  void countsLatestSuccessfulRecommendationPerApplicationAndAllTokens() {
    UUID reevaluated = insert("LANDING", "NEW", "2026-11-22T12:00:00Z");
    evaluation(reevaluated, "COMPLETED", 30, "DONE", "accept", 100, 20);
    evaluation(reevaluated, "COMPLETED", 20, "DONE", "reject", 100, 20);
    evaluation(reevaluated, "FAILED", 10, "FAILED", null, 7, 0);
    evaluation(
        insert("LANDING", "NEW", "2026-11-22T12:00:00Z"), "COMPLETED", 5, "DONE", "reject", 1, 1);
    insert("LANDING", "NEW", "2026-11-22T12:00:00Z");

    var stats = statsQuery.read(Instant.parse("2026-11-29T12:00:00Z"));

    assertThat(stats.byRecommendation()).containsExactlyInAnyOrderEntriesOf(Map.of("reject", 2L));
    assertThat(stats.totalTokens()).isEqualTo(249);
  }

  @Test
  void hasNoRecommendationsAndTokensWithoutEvaluations() {
    var stats = statsQuery.read(Instant.EPOCH);

    assertThat(stats.byRecommendation()).isEmpty();
    assertThat(stats.totalTokens()).isZero();
  }

  private void evaluation(
      UUID application,
      String jobStatus,
      int ageMinutes,
      String resultStatus,
      String recommendation,
      int promptTokens,
      int completionTokens) {
    UUID job = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO evaluation_jobs (id, application_id, request_payload, status, created_at,
                                     completed_at)
        VALUES (?, ?, '{}'::jsonb, ?, now() - ? * interval '1 minute',
                CASE WHEN ? = 'COMPLETED' THEN now() END)
        """,
        job,
        application,
        jobStatus,
        ageMinutes,
        jobStatus);
    jdbc.update(
        """
        INSERT INTO evaluation_results (job_id, result_payload, created_at)
        VALUES (?, jsonb_build_object('status', ?::text, 'recommendation', ?::text, 'usage',
                     jsonb_build_object('promptTokens', ?::int, 'completionTokens', ?::int)),
                now() - ? * interval '1 minute')
        """,
        job,
        resultStatus,
        recommendation,
        promptTokens,
        completionTokens,
        ageMinutes);
  }

  private UUID insert(String source, String status, String createdAt) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO applications (
          id, source, status, created_at, project_name, customer_organization, product_description,
          expected_result_mvp, tech_stack_requirements, deadline_text, customer_contact)
        VALUES (?, ?, ?, ?::timestamptz, 'Dashboard', 'Example team',
                'Reporting dashboard for the example team.', 'Reporting dashboard',
                'Java', 'One month', 'test@example.org')
        """,
        id,
        source,
        status,
        createdAt);
    return id;
  }

  private void transition(UUID id, String status, String at) {
    jdbc.update(
        """
        INSERT INTO application_status_history (application_id, new_status, created_at)
        VALUES (?, ?, ?::timestamptz)
        """,
        id,
        status,
        at);
  }
}
