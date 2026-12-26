package ru.yandex.masterbot.adapter.http.admin;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@AutoConfigureMockMvc
@Transactional
class ApplicationDetailsIntegrationTest extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void readsLandingApplicationWithOriginalPayloadAndHistory() throws Exception {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO applications (
          id, source, project_name, customer_organization, product_description,
          expected_result_mvp, tech_stack_requirements, deadline_text, customer_contact,
          raw_payload, status)
        VALUES (?, 'LANDING', 'Dashboard', 'Example team', 'Stored description of the dashboard.',
                'Reporting dashboard', 'Java', 'One month', 'test@example.org',
                '{"title":"Dashboard","meta":{"optional":null}}'::jsonb, 'IN_REVIEW')
        """,
        id);
    jdbc.update(
        """
        INSERT INTO application_status_history
          (application_id, old_status, new_status, changed_by, created_at)
        VALUES (?, 'NEW', 'IN_REVIEW', 'manager', now()),
               (?, NULL, 'NEW', NULL, now() - interval '1 minute')
        """,
        id,
        id);

    mvc.perform(
            get("/api/v1/applications/{id}", id).header("Authorization", "Bearer test-admin-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id.toString()))
        .andExpect(jsonPath("$.source").value("LANDING"))
        .andExpect(jsonPath("$.requester").value(nullValue()))
        .andExpect(jsonPath("$.brief.title").value("Dashboard"))
        .andExpect(jsonPath("$.brief.expectedResult").value("Reporting dashboard"))
        .andExpect(jsonPath("$.brief.description").value("Stored description of the dashboard."))
        .andExpect(jsonPath("$.rawPayload.meta.optional").value(nullValue()))
        .andExpect(jsonPath("$.statusHistory[0].fromStatus").value(nullValue()))
        .andExpect(jsonPath("$.statusHistory[0].toStatus").value("NEW"))
        .andExpect(jsonPath("$.statusHistory[1].actor").value("manager"))
        .andExpect(jsonPath("$.evaluation").value(nullValue()));
  }

  @Test
  void showsCompletedEvaluation() throws Exception {
    UUID application = insertApplication();
    insertJob(
        application,
        "COMPLETED",
        0,
        null,
        """
        {"status": "DONE", "recommendation": "accept", "finalReasons": ["Подходит команде"],
         "tasksAssessment": [{"task": "Каталог", "category": "accept", "reason": "Типовая"}],
         "questions": ["Сколько пользователей?"], "responseDraft": "Здравствуйте!",
         "degraded": false, "usage": {"promptTokens": 100, "completionTokens": 20},
         "model": "test-model", "evaluatorVersion": "0.1.0"}
        """);

    getCard(application)
        .andExpect(jsonPath("$.evaluation.status").value("COMPLETED"))
        .andExpect(jsonPath("$.evaluation.recommendation").value("accept"))
        .andExpect(jsonPath("$.evaluation.reasons[0]").value("Подходит команде"))
        .andExpect(jsonPath("$.evaluation.taskEvaluations[0].task").value("Каталог"))
        .andExpect(jsonPath("$.evaluation.taskEvaluations[0].category").value("accept"))
        .andExpect(jsonPath("$.evaluation.taskEvaluations[0].reason").value("Типовая"))
        .andExpect(jsonPath("$.evaluation.questions[0]").value("Сколько пользователей?"))
        .andExpect(jsonPath("$.evaluation.draftResponse").value("Здравствуйте!"))
        .andExpect(jsonPath("$.evaluation.degraded").value(false))
        .andExpect(jsonPath("$.evaluation.version").value("0.1.0"))
        .andExpect(jsonPath("$.evaluation.inputTokens").value(100))
        .andExpect(jsonPath("$.evaluation.outputTokens").value(20))
        .andExpect(jsonPath("$.evaluation.totalTokens").value(120))
        .andExpect(jsonPath("$.evaluation.lastError").value(nullValue()));
  }

  @Test
  void showsDegradedEvaluationWithoutDraft() throws Exception {
    UUID application = insertApplication();
    insertJob(
        application,
        "COMPLETED",
        0,
        null,
        """
        {"status": "DONE", "recommendation": "clarify", "finalReasons": [], "tasksAssessment": [],
         "questions": [], "responseDraft": null, "degraded": true}
        """);

    getCard(application)
        .andExpect(jsonPath("$.evaluation.degraded").value(true))
        .andExpect(jsonPath("$.evaluation.draftResponse").value(nullValue()))
        .andExpect(jsonPath("$.evaluation.totalTokens").value(0));
  }

  @Test
  void showsLatestJobEvenWhenItFailedWithoutResult() throws Exception {
    UUID application = insertApplication();
    insertJob(application, "COMPLETED", 10, null, "{\"recommendation\": \"accept\"}");
    insertJob(application, "FAILED", 0, "Evaluation timeout", null);

    getCard(application)
        .andExpect(jsonPath("$.evaluation.status").value("FAILED"))
        .andExpect(jsonPath("$.evaluation.lastError").value("Evaluation timeout"))
        .andExpect(jsonPath("$.evaluation.recommendation").value(nullValue()))
        .andExpect(jsonPath("$.evaluation.questions").isEmpty());
  }

  private ResultActions getCard(UUID application) throws Exception {
    return mvc.perform(
            get("/api/v1/applications/{id}", application)
                .header("Authorization", "Bearer test-admin-token"))
        .andExpect(status().isOk());
  }

  private UUID insertApplication() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO applications (
          id, source, project_name, customer_organization, product_description,
          expected_result_mvp, tech_stack_requirements, deadline_text, customer_contact)
        VALUES (?, 'LANDING', 'Dashboard', 'Example team', 'Stored description of the dashboard.',
                'Reporting dashboard', 'Java', 'One month', 'test@example.org')
        """,
        id);
    return id;
  }

  private void insertJob(
      UUID application, String status, int ageMinutes, String lastError, String result) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO evaluation_jobs (
          id, application_id, request_payload, status, last_error, created_at, completed_at)
        VALUES (?, ?, '{}'::jsonb, ?, ?, now() - ? * interval '1 minute',
                CASE WHEN ? = 'COMPLETED' THEN now() END)
        """,
        id,
        application,
        status,
        lastError,
        ageMinutes,
        status);
    if (result != null) {
      jdbc.update(
          "INSERT INTO evaluation_results (job_id, result_payload) VALUES (?, ?::jsonb)",
          id,
          result);
    }
  }
}
