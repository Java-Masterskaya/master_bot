package ru.yandex.masterbot.adapter.http.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.masterbot.config.SecurityConfig;
import ru.yandex.masterbot.port.ApplicationStatsQuery;

/** HTTP-тесты контроллера административной статистики. */
@WebMvcTest(StatsController.class)
@Import(SecurityConfig.class)
@TestPropertySource(
    properties = {"app.admin.token=admin-secret-token", "app.intake.token=intake-secret-token"})
class StatsControllerTest {

  private static final String ADMIN_TOKEN = "admin-secret-token";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private ApplicationStatsQuery statsQuery;

  @Test
  void getStatsReturnsRequestedMetrics() throws Exception {
    when(statsQuery.read(any()))
        .thenReturn(
            new ApplicationStatsQuery.Stats(
                Map.of("NEW", 2L), Map.of("LANDING", 2L), 1, 2, 3600L, Map.of("accept", 2L), 240));
    mockMvc
        .perform(get("/api/v1/stats").header("Authorization", "Bearer " + ADMIN_TOKEN))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applicationsByStatus.NEW").value(2))
        .andExpect(jsonPath("$.applicationsBySource.LANDING").value(2))
        .andExpect(jsonPath("$.applicationsLast7Days").value(1))
        .andExpect(jsonPath("$.applicationsLast30Days").value(2))
        .andExpect(jsonPath("$.medianTimeToDecisionSeconds").value(3600))
        .andExpect(jsonPath("$.applicationsByRecommendation.accept").value(2))
        .andExpect(jsonPath("$.totalTokens").value(240))
        .andExpect(jsonPath("$.topRequesters").doesNotExist());
  }

  @Test
  void getStatsWithoutTokenReturns401() throws Exception {
    mockMvc
        .perform(get("/api/v1/stats"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }

  @Test
  void getStatsWithIntakeTokenReturns401() throws Exception {
    mockMvc
        .perform(get("/api/v1/stats").header("Authorization", "Bearer intake-secret-token"))
        .andExpect(status().isUnauthorized());
  }
}
