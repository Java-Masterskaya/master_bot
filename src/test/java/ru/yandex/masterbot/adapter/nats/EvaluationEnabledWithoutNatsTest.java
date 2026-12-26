package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.outbox.OutboxRelay;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@AutoConfigureMockMvc
@Transactional
@TestPropertySource(
    properties = {
      "app.evaluation.enabled=true",
      "app.nats.url=nats://127.0.0.1:1",
      "app.outbox.delay=PT1H"
    })
class EvaluationEnabledWithoutNatsTest extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private OutboxRelay relay;

  @Test
  void acceptsApplicationAndKeepsEvaluationRequestInOutbox() throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/intake/applications")
                    .header("Authorization", "Bearer test-intake-token")
                    .header("Idempotency-Key", UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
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
                        """))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();

    relay.deliverReady();

    var event =
        jdbc.queryForMap(
            """
            SELECT status, attempts, last_error FROM outbox
            WHERE event_type = 'evaluation.requested' AND payload ->> 'applicationId' = ?
            """,
            JsonPath.<String>read(response, "$.id"));
    assertThat(event)
        .containsEntry("status", "PENDING")
        .containsEntry("attempts", 1)
        .containsEntry("last_error", "Failed to publish evaluation request");
  }

  @Test
  void reportsNatsAsDown() throws Exception {
    mvc.perform(get("/actuator/health")).andExpect(status().isServiceUnavailable());
  }
}
