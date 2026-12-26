package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.PullSubscribeOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ru.yandex.masterbot.application.outbox.OutboxRelay;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

/** Проходит путь оценки через настоящий NATS; оценщика заменяет пример из общего контракта. */
@Testcontainers
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.evaluation.enabled=true", "app.outbox.delay=PT1H"})
class EvaluationQueueContractTest extends AbstractIntegrationTest {

  private static final Path CONTRACTS = Path.of("contracts", "eval");

  @SuppressWarnings("resource")
  @Container
  static final GenericContainer<?> NATS =
      new GenericContainer<>(DockerImageName.parse("nats:2-alpine"))
          .withCommand("-js")
          .withExposedPorts(4222);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("app.nats.url", () -> "nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222));
  }

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private OutboxRelay relay;
  @Autowired private NatsConnector connector;

  private String applicationId;

  @AfterEach
  void deleteApplication() {
    jdbc.update("DELETE FROM outbox");
    jdbc.update("DELETE FROM intake_idempotency");
    jdbc.update("DELETE FROM applications WHERE id = ?::uuid", applicationId);
  }

  @Test
  void deliversRequestAndStoresContractResultOnce() throws Exception {
    applicationId = createApplication();
    relay.deliverReady();

    JsonNode request = takeRequest();
    assertThat(
            JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(Files.readString(CONTRACTS.resolve("eval.requests.v1.json")))
                .validate(request))
        .isEmpty();
    assertThat(request.path("applicationId").asText()).isEqualTo(applicationId);
    assertThat(request.toString()).doesNotContain("manager@example.com");

    String jobId = request.path("jobId").asText();
    ObjectNode result =
        (ObjectNode) mapper.readTree(CONTRACTS.resolve("examples/result.success.json").toFile());
    result.put("jobId", jobId);
    connector.jetStream().publish("eval.results.v1", mapper.writeValueAsBytes(result));
    connector.jetStream().publish("eval.results.v1", mapper.writeValueAsBytes(result));

    await()
        .atMost(Duration.ofSeconds(15))
        .until(() ->
            connector
                    .connection()
                    .jetStreamManagement()
                    .getConsumerInfo("EVAL", "results")
                    .getAckFloor()
                    .getConsumerSequence()
                == 2);
    assertThat(notifications(jobId)).hasSize(1);
    mvc.perform(
            get("/api/v1/applications/{id}", applicationId)
                .header("Authorization", "Bearer test-admin-token"))
        .andExpect(jsonPath("$.evaluation.status").value("COMPLETED"))
        .andExpect(
            jsonPath("$.evaluation.recommendation").value(result.path("recommendation").asText()))
        .andExpect(jsonPath("$.evaluation.reasons.length()").value(2))
        .andExpect(jsonPath("$.evaluation.taskEvaluations[1].category").value("clarify"))
        .andExpect(jsonPath("$.evaluation.questions.length()").value(1))
        .andExpect(
            jsonPath("$.evaluation.draftResponse").value(result.path("responseDraft").asText()))
        .andExpect(jsonPath("$.evaluation.version").value("1.0.0"))
        .andExpect(jsonPath("$.evaluation.totalTokens").value(1026));
  }

  private String createApplication() throws Exception {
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
    return mapper.readTree(response).path("id").asText();
  }

  private JsonNode takeRequest() throws Exception {
    JetStreamSubscription subscription =
        connector
            .jetStream()
            .subscribe(
                "eval.requests.v1", PullSubscribeOptions.builder().durable("evaluator").build());
    List<Message> messages = subscription.fetch(1, Duration.ofSeconds(5));
    assertThat(messages).hasSize(1);
    messages.getFirst().ack();
    return mapper.readTree(messages.getFirst().getData());
  }

  private List<String> notifications(String jobId) {
    return jdbc.queryForList(
        "SELECT text FROM outbox WHERE idempotency_key = ?",
        String.class,
        "evaluation:" + jobId + ":completed");
  }
}
