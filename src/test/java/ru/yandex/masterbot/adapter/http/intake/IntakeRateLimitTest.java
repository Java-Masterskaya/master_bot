package ru.yandex.masterbot.adapter.http.intake;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.masterbot.adapter.http.error.GlobalExceptionHandler;
import ru.yandex.masterbot.application.intake.IntakeApplicationService;
import ru.yandex.masterbot.config.RateLimitFilter;
import ru.yandex.masterbot.config.RequestSizeLimitFilter;
import ru.yandex.masterbot.config.SecurityConfig;
import ru.yandex.masterbot.domain.Application;

@WebMvcTest(IntakeController.class)
@Import({
  SecurityConfig.class,
  GlobalExceptionHandler.class,
  IntakeApplicationMapper.class,
  RateLimitFilter.class,
  RequestSizeLimitFilter.class
})
@TestPropertySource(
    properties = {
      "app.admin.token=admin-secret-token",
      "app.intake.token=intake-secret-token",
      "app.intake.rate-limit.rps=1",
      "app.intake.rate-limit.burst=1",
      "app.intake.max-body-bytes=65536"
    })
public class IntakeRateLimitTest {

  private static final String INTAKE_TOKEN = "intake-secret-token";
  private static final String BODY =
      """
      {
      	"projectName": "CRM",
      	"customerOrganization": "ООО Ромашка",
      	"productDescription": "Нужно создать CRM для автоматизации работы отдела продаж.",
      	"expectedResultMvp": "Автоматизация отдела продаж",
      	"techStackRequirements": "Java, Spring Boot",
      	"deadlineText": "3 месяца",
      	"customerContact": "manager@example.com"
      }
      """;

  @Autowired private MockMvc mockMvc;

  @MockitoBean IntakeApplicationService intakeApplicationService;

  @Test
  void secondRequestReturns429() throws Exception {
    Application app = Application.create(UUID.randomUUID(), 1L, "LANDING");
    when(intakeApplicationService.accept(any(), any(), any(), any()))
        .thenReturn(new IntakeApplicationService.Result(app, true));

    mockMvc
        .perform(
            post("/api/v1/intake/applications")
                .header("Authorization", "Bearer " + INTAKE_TOKEN)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isCreated());

    mockMvc
        .perform(
            post("/api/v1/intake/applications")
                .header("Authorization", "Bearer " + INTAKE_TOKEN)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isTooManyRequests());
  }
}
