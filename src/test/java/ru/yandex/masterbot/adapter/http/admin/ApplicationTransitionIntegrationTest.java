package ru.yandex.masterbot.adapter.http.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.AbstractIntegrationTest;
import ru.yandex.masterbot.application.Requester;
import ru.yandex.masterbot.application.application.ApplicationService;

@AutoConfigureMockMvc
@Transactional
@TestPropertySource(
    properties = {"app.managers-chat.channel=yandex360", "app.managers-chat.chat-id=manager-chat"})
class ApplicationTransitionIntegrationTest extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ApplicationService applications;

  @Test
  void repeatReturnsCurrentStatusWithoutAnotherHistoryEntryOrNotification() throws Exception {
    var application =
        applications.create(
            null,
            "TELEGRAM",
            new Requester("TELEGRAM", "requester", "requester-chat", "Requester"));
    for (String actor : new String[] {"first-manager", "second-manager"}) {
      mvc.perform(
              post("/api/v1/applications/{id}/transitions", application.id())
                  .header("X-Actor", actor)
                  .header("Authorization", "Bearer test-admin-token")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"status\":\"IN_REVIEW\"}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.status").value("IN_REVIEW"))
          .andExpect(jsonPath("$.version").value(1));
    }

    assertThat(
            jdbc.queryForList(
                "SELECT changed_by FROM application_status_history WHERE application_id = ?",
                String.class,
                application.id()))
        .containsExactly("first-manager");
    assertThat(
            jdbc.queryForList(
                """
                SELECT recipient FROM outbox
                WHERE event_type = 'APPLICATION_STATUS_CHANGED' AND idempotency_key LIKE ?
                """,
                String.class,
                "application:" + application.id() + ":%"))
        .containsExactlyInAnyOrder("manager-chat", "requester-chat");
  }
}
