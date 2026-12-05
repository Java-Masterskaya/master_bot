package ru.yandex.masterbot.adapter.http.admin;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.config.SecurityConfig;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.IllegalStatusTransitionException;

@WebMvcTest(ApplicationController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
@TestPropertySource(
    properties = {"app.admin.token=admin-secret-token", "app.intake.token=intake-secret-token"})
class ApplicationControllerTest {

  private static final String ADMIN_TOKEN = "admin-secret-token";
  private static final UUID ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ApplicationService applicationService;

  @Test
  void getApplicationsReturnsNotImplemented() throws Exception {
    mockMvc
        .perform(
            get("/api/v1/applications")
                .header("Authorization", "Bearer " + ADMIN_TOKEN)
                .queryParam("status", "IN_REVIEW")
                .queryParam("source", "LANDING")
                .queryParam("recommendation", "ACCEPT")
                .queryParam("createdFrom", "2026-11-01T00:00:00Z")
                .queryParam("createdTo", "2026-11-23T23:59:59Z")
                .queryParam("requester", "ivanov")
                .queryParam("q", "CRM")
                .queryParam("cursor", "next-page-cursor")
                .queryParam("limit", "50"))
        .andExpect(status().isNotImplemented());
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
  void restartEvaluationReturnsNotImplemented() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/applications/550e8400-e29b-41d4-a716-446655440000/evaluations")
                .header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isNotImplemented());
  }

  @Test
  void getApplicationReturnsNotImplemented() throws Exception {
    mockMvc
        .perform(
            get("/api/v1/applications/550e8400-e29b-41d4-a716-446655440000")
                .header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isNotImplemented());
  }
}
