package ru.yandex.masterbot.adapter.http.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import ru.yandex.masterbot.adapter.http.error.GlobalExceptionHandler;
import ru.yandex.masterbot.application.intake.IdempotencyConflictException;
import ru.yandex.masterbot.application.intake.IntakeApplicationService;
import ru.yandex.masterbot.config.AdminTokenFilter;
import ru.yandex.masterbot.config.IntakeTokenFilter;
import ru.yandex.masterbot.config.RateLimitFilter;
import ru.yandex.masterbot.config.RequestSizeLimitFilter;
import ru.yandex.masterbot.config.SecurityConfig;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.requester.Requester;

@WebMvcTest(IntakeController.class)
@Import({
  SecurityConfig.class, GlobalExceptionHandler.class, IntakeApplicationMapper.class,
  RateLimitFilter.class, RequestSizeLimitFilter.class, IntakeTokenFilter.class,
  AdminTokenFilter.class
})
@TestPropertySource(
    properties = {
      "app.admin.token=admin-secret-token",
      "app.intake.token=intake-secret-token",
      "app.intake.rate-limit.rps=1000",
      "app.intake.rate-limit.burst=1000",
      "app.intake.max-body-bytes=65536"
    })
class IntakeControllerTest {

  private static final String IDEMPOTENCY_KEY = "550e8400-e29b-41d4-a716-446655440000";
  private static final String INTAKE_TOKEN = "intake-secret-token";
  private static final String VALID_BODY =
      """
      {
      	"projectName": "CRM",
      	"customerOrganization": "ООО Ромашка",
      	"productDescription": "Нужно создать CRM для отдела продаж",
      	"expectedResultMvp": "Автоматизация отдела продаж",
      	"techStackRequirements": "Java, Spring Boot",
      	"deadlineText": "3 месяца",
      	"customerContact": "manager@example.com"
      }
      """;

  @Autowired private MockMvc mockMvc;
  @MockitoBean IntakeApplicationService intakeApplicationService;

  // 201
  @Test
  void createApplicationReturnsCreated() throws Exception {
    Application app = Application.create(UUID.randomUUID(), 1001L, "LANDING");
    when(intakeApplicationService.accept(any(), any(), any(), any()))
        .thenReturn(new IntakeApplicationService.Result(app, true));

    mockMvc
        .perform(
            post("/api/v1/intake/applications")
                .header("Authorization", "Bearer " + INTAKE_TOKEN)
                .header("Idempotency-Key", IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_BODY))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").value(app.id().toString()))
        .andExpect(jsonPath("$.number").value(1001));
  }

  @Test
  void idempotencyConflictReturns422() throws Exception {
    when(intakeApplicationService.accept(any(), any(), any(), any()))
        .thenThrow(new IdempotencyConflictException(IDEMPOTENCY_KEY));

    mockMvc
        .perform(
            post("/api/v1/intake/applications")
                .header("Authorization", "Bearer " + INTAKE_TOKEN)
                .header("Idempotency-Key", IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_BODY))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.title").value("Idempotency conflict"))
        .andExpect(jsonPath("$.idempotencyKey").value(IDEMPOTENCY_KEY));
  }

  @Test
  void listsEveryMissingFieldWhenOnlyDescriptionAndContactAreSent() throws Exception {
    postIntake(
            """
            {
              "productDescription": "Нужно создать CRM для отдела продаж",
              "customerContact": "manager@example.com"
            }
            """)
        .andExpect(status().isUnprocessableEntity())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.title").value("Validation failed"))
        .andExpect(jsonPath("$.status").value(422))
        .andExpect(
            jsonPath("$.fieldErrors[*].field")
                .value(
                    containsInAnyOrder(
                        "projectName",
                        "customerOrganization",
                        "expectedResultMvp",
                        "techStackRequirements",
                        "deadlineText")));
    verifyNoInteractions(intakeApplicationService);
  }

  @ParameterizedTest
  @CsvSource({
    "projectName, CRM, '  я  '",
    "customerOrganization, ООО Ромашка, Я",
    "productDescription, Нужно создать CRM для отдела продаж, Слишком коротко",
    "expectedResultMvp, Автоматизация отдела продаж, Коротко",
    "techStackRequirements, 'Java, Spring Boot', '   '",
    "deadlineText, 3 месяца, '   '",
    "customerContact, manager@example.com, '   '"
  })
  void rejectsFieldThatBotWouldReject(String field, String valid, String invalid) throws Exception {
    postIntake(VALID_BODY.replace("\"" + valid + "\"", "\"" + invalid + "\""))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.fieldErrors.length()").value(1))
        .andExpect(jsonPath("$.fieldErrors[0].field").value(field))
        .andExpect(jsonPath("$.fieldErrors[0].message").value(hintFor(field)));
  }

  @Test
  void countsLengthInCodePointsAndTrimsLikeBot() throws Exception {
    Application app = Application.create(UUID.randomUUID(), 1001L, "LANDING");
    when(intakeApplicationService.accept(any(), any(), any(), any()))
        .thenReturn(new IntakeApplicationService.Result(app, true));

    postIntake(VALID_BODY.replace("\"CRM\"", "\"  " + "😀".repeat(200) + "  \""))
        .andExpect(status().isCreated());

    ArgumentCaptor<Brief> brief = ArgumentCaptor.forClass(Brief.class);
    verify(intakeApplicationService).accept(any(), any(), brief.capture(), any());
    assertThat(brief.getValue().answers().get(BriefField.PROJECT_NAME)).isEqualTo("😀".repeat(200));
  }

  @Test
  void trimsRequesterNameTakenFromOrganization() throws Exception {
    Application app = Application.create(UUID.randomUUID(), 1001L, "LANDING");
    when(intakeApplicationService.accept(any(), any(), any(), any()))
        .thenReturn(new IntakeApplicationService.Result(app, true));

    postIntake(VALID_BODY.replace("ООО Ромашка", " ".repeat(300) + "ООО Ромашка"))
        .andExpect(status().isCreated());

    ArgumentCaptor<Requester> requester = ArgumentCaptor.forClass(Requester.class);
    verify(intakeApplicationService).accept(any(), any(), any(), requester.capture());
    assertThat(requester.getValue().name()).isEqualTo("ООО Ромашка");
  }

  private ResultActions postIntake(String body) throws Exception {
    return mockMvc.perform(
        post("/api/v1/intake/applications")
            .header("Authorization", "Bearer " + INTAKE_TOKEN)
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private static String hintFor(String field) {
    return switch (field) {
      case "projectName" -> BriefField.PROJECT_NAME.errorHint();
      case "customerOrganization" -> BriefField.CUSTOMER_ORGANIZATION.errorHint();
      case "productDescription" -> BriefField.PRODUCT_DESCRIPTION.errorHint();
      case "expectedResultMvp" -> BriefField.EXPECTED_RESULT_MVP.errorHint();
      case "techStackRequirements" -> BriefField.TECH_STACK_REQUIREMENTS.errorHint();
      case "deadlineText" -> BriefField.DEADLINE_TEXT.errorHint();
      case "customerContact" -> BriefField.CUSTOMER_CONTACT.errorHint();
      default -> throw new IllegalArgumentException(field);
    };
  }

  // ── Негативные сценарии безопасности ──

  @Test
  void createApplicationWithoutTokenReturns401() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/intake/applications")
                .header("Idempotency-Key", IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }

  @Test
  void createApplicationWithAdminTokenReturns401() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/intake/applications")
                .header("Authorization", "Bearer admin-secret-token")
                .header("Idempotency-Key", IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());
  }
}
