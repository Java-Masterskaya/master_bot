package ru.yandex.masterbot.application.evaluation.watchlog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.evaluation.EvaluationResultService;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.evaluation.enabled=true")
class EvaluationWatchdogIntegrationTest extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private EvaluationWatchdog watchdog;
  @Autowired private EvaluationResultService results;
  @Autowired private ObjectMapper mapper;
  @Autowired private MockMvc mvc;

  @Test
  void failsPendingJobWithoutResultAfterSixtyMinutesByDefault() {
    final UUID expired = createPendingJob(createApplication(), 61);
    final UUID recent = createPendingJob(createApplication(), 59);

    watchdog.failExpiredJobs();

    assertThat(jobStatus(expired)).isEqualTo("FAILED");
    assertThat(
            jdbc.queryForObject(
                "SELECT last_error FROM evaluation_jobs WHERE id = ?", String.class, expired))
        .isEqualTo("Evaluation timeout");
    assertThat(jobStatus(recent)).isEqualTo("PENDING");
  }

  @Test
  void allowsRestartAfterTimeout() throws Exception {
    UUID application = createApplication();
    createPendingJob(application, 61);

    watchdog.failExpiredJobs();

    restart(application, 202);
  }

  @Test
  void deliversLateResultOfExpiredJobOnce() {
    UUID job = createPendingJob(createApplication(), 61);
    watchdog.failExpiredJobs();

    results.accept(result(job));
    results.accept(result(job));

    assertThat(jobStatus(job)).isEqualTo("COMPLETED");
    assertThat(notifications(job)).hasSize(1);
  }

  @Test
  void ignoresLateResultWhenEvaluationWasRestarted() throws Exception {
    UUID application = createApplication();
    UUID job = createPendingJob(application, 61);
    watchdog.failExpiredJobs();
    restart(application, 202);

    results.accept(result(job));

    assertThat(jobStatus(job)).isEqualTo("FAILED");
    assertThat(notifications(job)).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM evaluation_results WHERE job_id = ?", Integer.class, job))
        .isZero();
  }

  private void restart(UUID application, int expectedStatus) throws Exception {
    mvc.perform(
            post("/api/v1/applications/{id}/evaluations", application)
                .header("Authorization", "Bearer test-admin-token"))
        .andExpect(status().is(expectedStatus));
  }

  private ObjectNode result(UUID job) {
    return mapper
        .createObjectNode()
        .put("schemaVersion", "1.0")
        .put("jobId", job.toString())
        .put("status", "DONE")
        .put("recommendation", "accept");
  }

  private String jobStatus(UUID job) {
    return jdbc.queryForObject(
        "SELECT status FROM evaluation_jobs WHERE id = ?", String.class, job);
  }

  private List<String> notifications(UUID job) {
    return jdbc.queryForList(
        "SELECT text FROM outbox WHERE idempotency_key = ?",
        String.class,
        "evaluation:" + job + ":completed");
  }

  private UUID createApplication() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO applications (
          id, source, project_name, customer_organization, product_description,
          expected_result_mvp, tech_stack_requirements, deadline_text, customer_contact)
        VALUES (?, 'LANDING', 'Dashboard', 'Example team', 'Reporting dashboard for the team.',
                'Reporting dashboard', 'Java', 'One month', 'test@example.org')
        """,
        id);
    return id;
  }

  private UUID createPendingJob(UUID application, int ageMinutes) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO evaluation_jobs (id, application_id, request_payload, created_at)
        VALUES (?, ?, '{}'::jsonb, now() - ? * interval '1 minute')
        """,
        id,
        application,
        ageMinutes);
    return id;
  }
}
