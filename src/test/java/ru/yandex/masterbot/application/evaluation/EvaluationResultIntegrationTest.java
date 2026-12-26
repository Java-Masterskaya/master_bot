package ru.yandex.masterbot.application.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Transactional
@TestPropertySource(properties = "spring.datasource.hikari.pool-name=evaluation-results-test")
class EvaluationResultIntegrationTest extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private EvaluationResultService service;
  @Autowired private ObjectMapper mapper;

  @Test
  void unknownRecommendationAndRedeliveryProduceOneResultAndNotification() {
    UUID id = createJob();
    var result =
        mapper
            .createObjectNode()
            .put("schemaVersion", "1.0")
            .put("jobId", id.toString())
            .put("status", "DONE")
            .put("recommendation", "unknown");
    result.putArray("finalReasons").add("Причина");
    result.putArray("questions").add("Вопрос");
    service.accept(result);
    service.accept(result);

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM evaluation_jobs WHERE id = ?", String.class, id))
        .isEqualTo("COMPLETED");
    assertThat(
            jdbc.queryForList(
                """
                SELECT result_payload ->> 'recommendation'
                FROM evaluation_results WHERE job_id = ?
                """,
                String.class,
                id))
        .containsExactly("expertise");
    assertThat(
            jdbc.queryForList(
                "SELECT text FROM outbox WHERE idempotency_key = ?",
                String.class,
                "evaluation:" + id + ":completed"))
        .singleElement()
        .asString()
        .contains("expertise", "Причина", "Вопросов: 1");
  }

  @Test
  void marksDegradedEvaluationInNotification() {
    UUID id = createJob();

    service.accept(
        mapper
            .createObjectNode()
            .put("schemaVersion", "1.0")
            .put("jobId", id.toString())
            .put("status", "DONE")
            .put("recommendation", "accept")
            .put("degraded", true));

    assertThat(
            jdbc.queryForObject(
                "SELECT text FROM outbox WHERE idempotency_key = ?",
                String.class,
                "evaluation:" + id + ":completed"))
        .contains("Оценка неполная");
  }

  @Test
  void failedResultReleasesJobWithoutCompletionTimestamp() {
    UUID id = createJob();
    service.accept(
        mapper
            .createObjectNode()
            .put("schemaVersion", "1.0")
            .put("jobId", id.toString())
            .put("status", "FAILED"));
    assertThat(
            jdbc.queryForObject(
                """
                SELECT status = 'FAILED' AND completed_at IS NULL
                  AND locked_at IS NULL AND locked_by IS NULL FROM evaluation_jobs WHERE id = ?
                """,
                Boolean.class,
                id))
        .isTrue();
  }

  private UUID createJob() {
    UUID app = UUID.randomUUID();
    UUID job = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO applications (
          id, source, project_name, customer_organization, product_description,
          expected_result_mvp, tech_stack_requirements, deadline_text, customer_contact)
        VALUES (?, 'LANDING', 'Dashboard', 'Example team', 'Reporting dashboard for the team.',
                'Reporting dashboard', 'Java', 'One month', 'test@example.org')
        """,
        app);
    jdbc.update(
        """
        INSERT INTO evaluation_jobs
          (id, application_id, request_payload, status, locked_at, locked_by)
        VALUES (?, ?, '{}'::jsonb, 'RUNNING', now(), 'test')
        """,
        job,
        app);
    return job;
  }
}
