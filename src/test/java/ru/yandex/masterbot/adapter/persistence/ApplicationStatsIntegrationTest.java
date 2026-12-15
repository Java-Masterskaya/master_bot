package ru.yandex.masterbot.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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
