package ru.yandex.masterbot.adapter.http.admin;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import ru.yandex.masterbot.adapter.http.error.GlobalExceptionHandler;
import ru.yandex.masterbot.application.admin.ApplicationListService;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.evaluation.EvaluationApplicationService;
import ru.yandex.masterbot.application.evaluation.exception.ApplicationNotFoundException;
import ru.yandex.masterbot.application.evaluation.exception.EvaluationDisabledException;
import ru.yandex.masterbot.config.SecurityConfig;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.IllegalStatusTransitionException;
import ru.yandex.masterbot.port.ApplicationDetailsQuery;
import ru.yandex.masterbot.port.ApplicationListQuery;

@WebMvcTest(ApplicationController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(
    properties = {"app.admin.token=admin-secret-token", "app.intake.token=intake-secret-token"})
class ApplicationControllerTest {

  @MockitoBean private ApplicationListService applicationListService;

  private static final String ADMIN_TOKEN = "admin-secret-token";
  private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ApplicationService applicationService;
  @MockitoBean private ApplicationDetailsQuery applicationDetails;

  @MockitoBean private EvaluationApplicationService evaluationApplicationService;

  @Test
  void getApplicationsReturnsPage() throws Exception {
    UUID applicationId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    Instant createdAt = Instant.parse("2026-11-24T10:00:00Z");

    ApplicationListService.Page page =
        new ApplicationListService.Page(
            List.of(
                new ApplicationListQuery.Item(
                    applicationId,
                    123L,
                    "CRM для отдела продаж",
                    "LANDING",
                    "IN_REVIEW",
                    "Иван Иванов",
                    createdAt)),
            "next-page-cursor");

    when(applicationListService.list(
            eq("IN_REVIEW"),
            eq("LANDING"),
            eq("ACCEPT"),
            eq(Instant.parse("2026-11-01T00:00:00Z")),
            eq(Instant.parse("2026-11-23T23:59:59Z")),
            eq("CRM"),
            eq("next-page-cursor"),
            eq(50)))
        .thenReturn(page);

    mockMvc
        .perform(
            get("/api/v1/applications")
                .header("Authorization", "Bearer " + ADMIN_TOKEN)
                .queryParam("status", "IN_REVIEW")
                .queryParam("source", "LANDING")
                .queryParam("recommendation", "ACCEPT")
                .queryParam("createdFrom", "2026-11-01T00:00:00Z")
                .queryParam("createdTo", "2026-11-23T23:59:59Z")
                .queryParam("q", "CRM")
                .queryParam("cursor", "next-page-cursor")
                .queryParam("limit", "50"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(applicationId.toString()))
        .andExpect(jsonPath("$.items[0].number").value(123))
        .andExpect(jsonPath("$.items[0].title").value("CRM для отдела продаж"))
        .andExpect(jsonPath("$.items[0].source").value("LANDING"))
        .andExpect(jsonPath("$.items[0].status").value("IN_REVIEW"))
        .andExpect(jsonPath("$.items[0].requesterName").value("Иван Иванов"))
        .andExpect(jsonPath("$.items[0].createdAt").value("2026-11-24T10:00:00Z"))
        .andExpect(jsonPath("$.nextCursor").value("next-page-cursor"));

    verify(applicationListService)
        .list(
            "IN_REVIEW",
            "LANDING",
            "ACCEPT",
            Instant.parse("2026-11-01T00:00:00Z"),
            Instant.parse("2026-11-23T23:59:59Z"),
            "CRM",
            "next-page-cursor",
            50);
  }

  @Test
  void transitionReturnsStatusAndVersion() throws Exception {
    when(applicationService.transition(ID, ApplicationStatus.IN_REVIEW, "manager", null))
        .thenReturn(Application.restore(ID, 1, "LANDING", ApplicationStatus.IN_REVIEW, 1, null));
    transition("IN_REVIEW")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(ID.toString()))
        .andExpect(jsonPath("$.status").value("IN_REVIEW"))
        .andExpect(jsonPath("$.version").value(1));
  }

  @Test
  void versionConflictReturns409() throws Exception {
    when(applicationService.transition(ID, ApplicationStatus.IN_REVIEW, "manager", null))
        .thenThrow(new OptimisticLockingFailureException("conflict"));
    transition("IN_REVIEW")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409));
  }

  @Test
  void invalidTransitionReturns422() throws Exception {
    when(applicationService.transition(ID, ApplicationStatus.ACCEPTED, "manager", null))
        .thenThrow(
            new IllegalStatusTransitionException(
                ApplicationStatus.NEW, ApplicationStatus.ACCEPTED));
    transition("ACCEPTED")
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.status").value(422));
  }

  private ResultActions transition(String status) throws Exception {
    return mockMvc.perform(
        post("/api/v1/applications/{id}/transitions", ID)
            .header("Authorization", "Bearer " + ADMIN_TOKEN)
            .header("X-Actor", "manager")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"status\":\"%s\"}".formatted(status)));
  }

  @Test
  void transitionWithoutStatusReturnsValidationProblem() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/applications/550e8400-e29b-41d4-a716-446655440000/transitions")
                .header("Authorization", "Bearer " + ADMIN_TOKEN)
                .header("X-Actor", "manager")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "comment": "Начали проверку заявки"
                    }
                    """))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.title").value("Validation failed"))
        .andExpect(jsonPath("$.status").value(422))
        .andExpect(jsonPath("$.fieldErrors[0].field").value("status"))
        .andExpect(jsonPath("$.fieldErrors[0].message").value("Статус обязателен"));
  }

  @Test
  void restartEvaluationReturnsAccepted() throws Exception {
    UUID applicationId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    mockMvc
        .perform(
            post("/api/v1/applications/" + applicationId + "/evaluations")
                .header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isAccepted());

    verify(evaluationApplicationService).restartEvaluation(applicationId);
  }

  @Test
  void missingApplicationReturnsProblemDetail() throws Exception {
    mockMvc
        .perform(
            get("/api/v1/applications/550e8400-e29b-41d4-a716-446655440000")
                .header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(404));
  }

  @Test
  void restartEvaluationReturnsNotFoundWhenApplicationDoesNotExist() throws Exception {
    UUID applicationId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    doThrow(new ApplicationNotFoundException(applicationId))
        .when(evaluationApplicationService)
        .restartEvaluation(applicationId);

    mockMvc
        .perform(
            post("/api/v1/applications/" + applicationId + "/evaluations")
                .header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.status").value(404));
  }

  @Test
  void restartEvaluationReturnsConflictWhenEvaluationDisabled() throws Exception {
    UUID applicationId = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    doThrow(new EvaluationDisabledException())
        .when(evaluationApplicationService)
        .restartEvaluation(applicationId);

    mockMvc
        .perform(
            post("/api/v1/applications/" + applicationId + "/evaluations")
                .header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.title").value("Evaluation disabled"));
  }
}
