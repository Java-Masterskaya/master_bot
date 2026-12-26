package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@AutoConfigureMockMvc
@TestPropertySource(
    properties = {"app.evaluation.enabled=false", "app.nats.url=nats://127.0.0.1:1"})
class EvaluationDisabledWithoutNatsTest extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;
  @Autowired private ApplicationContext context;

  @Test
  void isHealthyWithoutNatsComponents() throws Exception {
    assertThat(context.containsBean("nats")).isFalse();
    assertThat(context.getBeanNamesForType(EvaluationResultConsumer.class)).isEmpty();
    mvc.perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }
}
