package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;

import io.nats.client.JetStreamManagement;
import io.nats.client.api.StreamInfo;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ru.yandex.masterbot.application.evaluation.EvaluationRequest;
import ru.yandex.masterbot.application.outbox.OutboxRelay;
import ru.yandex.masterbot.application.outbox.OutboxWriter;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Testcontainers
@TestPropertySource(properties = "app.outbox.delay=PT1H")
class NatsContextLoadTest extends AbstractIntegrationTest {

  private static final String STREAM = "EVAL";
  private static final String SUBJECT = "eval.requests.v1";
  private static final String EVENT_TYPE = "evaluation.requested";

  @SuppressWarnings("resource")
  @Container
  static final GenericContainer<?> NATS =
      new GenericContainer<>(DockerImageName.parse("nats:2-alpine"))
          .withCommand("-js")
          .withExposedPorts(4222);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("app.evaluation.enabled", () -> "true");
    registry.add("app.nats.url", () -> "nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222));
  }

  @Autowired private OutboxWriter outboxWriter;

  @Autowired private OutboxRelay outboxRelay;

  @Autowired private NatsConnector connector;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void publishesEvaluationRequestThroughOutboxRelayExactlyOnce() throws Exception {
    UUID jobId = UUID.randomUUID();
    UUID applicationId = UUID.randomUUID();
    String idempotencyKey = EVENT_TYPE + ":" + jobId;

    EvaluationRequest request =
        new EvaluationRequest(
            "1.0", jobId, applicationId, "Описание проекта для интеграционного теста");

    // OutboxWriter требует активную транзакцию.
    // Коммит завершается до запуска relay.
    TransactionTemplate transaction = new TransactionTemplate(transactionManager);

    Boolean inserted =
        transaction.execute(
            status -> outboxWriter.enqueuePayload(EVENT_TYPE, request, idempotencyKey));

    assertThat(inserted).isTrue();

    assertThat(outboxStatus(idempotencyKey)).isEqualTo("PENDING");

    JetStreamManagement jetStreamManagement = connector.connection().jetStreamManagement();

    // Сохраняем количество сообщений до публикации.
    long messagesBefore = jetStreamManagement.getStreamInfo(STREAM).getStreamState().getMsgCount();

    // Relay забирает событие из БД и публикует его в настоящий JetStream.
    outboxRelay.deliverReady();

    long messagesAfterFirstDelivery =
        jetStreamManagement.getStreamInfo(STREAM).getStreamState().getMsgCount();

    assertThat(messagesAfterFirstDelivery).isEqualTo(messagesBefore + 1);

    assertThat(outboxStatus(idempotencyKey)).isEqualTo("SENT");
    assertThat(outboxAttempts(idempotencyKey)).isEqualTo(1);

    assertThat(messagesAfterFirstDelivery).isEqualTo(messagesBefore + 1);

    // Повторный запуск relay не должен повторно отправить уже доставленное событие.
    outboxRelay.deliverReady();

    assertThat(outboxStatus(idempotencyKey)).isEqualTo("SENT");
    assertThat(outboxAttempts(idempotencyKey)).isEqualTo(1);

    StreamInfo streamInfo = jetStreamManagement.getStreamInfo(STREAM);

    assertThat(streamInfo.getStreamState().getMsgCount()).isEqualTo(messagesAfterFirstDelivery);
  }

  private String outboxStatus(String idempotencyKey) {
    return jdbc.queryForObject(
        "SELECT status FROM outbox WHERE idempotency_key = ?", String.class, idempotencyKey);
  }

  private int outboxAttempts(String idempotencyKey) {
    return jdbc.queryForObject(
        "SELECT attempts FROM outbox WHERE idempotency_key = ?", Integer.class, idempotencyKey);
  }
}
