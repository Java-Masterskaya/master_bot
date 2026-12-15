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
}
