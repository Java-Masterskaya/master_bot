package ru.yandex.masterbot.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.adapter.persistence.adapter.OutboxStoreAdapter;
import ru.yandex.masterbot.adapter.persistence.entity.OutboxEntity;
import ru.yandex.masterbot.adapter.persistence.outbox.JdbcOutboxStore;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.application.evaluation.EvaluationResultService;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.config.ClockConfiguration;
import ru.yandex.masterbot.config.OutboxConfiguration;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;
import ru.yandex.masterbot.test.TestcontainersConfiguration;

/** Проверяет production-регистрацию доставки с PostgreSQL и тестовыми транспортами. */
@SpringBootTest(
    classes = OutboxDeliveryIntegrationTest.TestApplication.class,
    properties = {
      "app.channels.telegram.enabled=true",
      "app.channels.telegram.token=test-token",
      "app.channels.yandex360.enabled=true",
      "app.channels.yandex360.token=test-token",
      "app.managers-chat.channel=telegram",
      "app.managers-chat.chat-id=evaluation-managers-chat"
    })
@ActiveProfiles("test")
class OutboxDeliveryIntegrationTest {

  @Autowired private ChannelRegistry registry;
  @Autowired private List<ChannelAdapter> adapters;
  @Autowired private List<OutboxHandler> handlers;
  @Autowired private OutboxRelay relay;
  @Autowired private OutboxWriter writer;
  @Autowired private EvaluationResultService evaluationResults;
  @Autowired private ObjectMapper mapper;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactionManager;

  private String key;
  private UUID resultApplicationId;

  @BeforeEach
  void prepareTransports() {
    key = "out-03:" + UUID.randomUUID();
    for (Channel channel : Channel.values()) {
      reset(registry.sender(channel), registry.classifier(channel));
    }
  }

  @AfterEach
  void deleteTaskRecord() {
    jdbc.update("DELETE FROM outbox WHERE idempotency_key IN (?, ?)", key, key + ":available");
    if (resultApplicationId != null) {
      jdbc.update("DELETE FROM applications WHERE id = ?", resultApplicationId);
    }
  }

  @Test
  void registersProductionHandlers() {
    assertThat(handlers)
        .extracting(OutboxHandler::eventType)
        .containsExactlyInAnyOrder(
            "DIALOG_MESSAGE",
            "APPLICATION_CREATED",
            "APPLICATION_STATUS_CHANGED",
            "EVALUATION_COMPLETED");
  }

  @Test
  void savesEvaluationResultAndDeliversNotificationToManagers() throws Exception {
    resultApplicationId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    key = "evaluation:" + jobId + ":completed";

    jdbc.update(
        """
        INSERT INTO applications (
          id, source, project_name, customer_organization, product_description,
          expected_result_mvp, tech_stack_requirements, deadline_text, customer_contact)
        VALUES (?, 'LANDING', 'Dashboard', 'Example team', 'Reporting dashboard for the team.',
                'Reporting dashboard', 'Java', 'One month', 'test@example.org')
        """,
        resultApplicationId);
    jdbc.update(
        """
        INSERT INTO evaluation_jobs (id, application_id, request_payload)
        VALUES (?, ?, '{}'::jsonb)
        """,
        jobId,
        resultApplicationId);
    JsonNode result =
        mapper.readTree(
            """
            {
              "schemaVersion": "1.0", "jobId": "%s", "status": "DONE",
              "recommendation": "accept", "finalReasons": ["Подходит команде."],
              "tasksAssessment": [], "questions": ["Каковы сроки?"], "responseDraft": null,
              "degraded": false, "errors": [], "usage": {"promptTokens": 0, "completionTokens": 0},
              "model": "prepared-result", "evaluatorVersion": "test", "durationMs": 1
            }
            """
                .formatted(jobId));

    evaluationResults.accept(result);

    assertThat(
            mapper.readTree(
                jdbc.queryForObject(
                    "SELECT result_payload FROM evaluation_results WHERE job_id = ?",
                    String.class,
                    jobId)))
        .isEqualTo(result);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM evaluation_jobs WHERE id = ?", String.class, jobId))
        .isEqualTo("COMPLETED");
    assertThat(
            jdbc.queryForMap(
                "SELECT event_type, channel, recipient, payload FROM outbox WHERE idempotency_key ="
                    + " ?",
                key))
        .containsEntry("event_type", "EVALUATION_COMPLETED")
        .containsEntry("channel", "telegram")
        .containsEntry("recipient", "evaluation-managers-chat")
        .containsEntry("payload", null);
    assertRecord(key, "PENDING", 0);

    relay.deliverReady();

    Long number =
        jdbc.queryForObject(
            "SELECT number FROM applications WHERE id = ?", Long.class, resultApplicationId);
    OutgoingMessage expected =
        new OutgoingMessage(
            new Target(Channel.TELEGRAM, "evaluation-managers-chat"),
            "Оценка заявки №" + number + ": accept\nПодходит команде.\nВопросов: 1",
            List.of(),
            key);

    verify(registry.sender(Channel.TELEGRAM)).send(expected);
    verifyNoMoreInteractions(registry.sender(Channel.TELEGRAM));
    verifyNoInteractions(registry.sender(Channel.YANDEX360));
    assertRecord("SENT");
  }

  @ParameterizedTest
  @MethodSource("messageCases")
  void deliversEachEventThroughItsChannel(String type, Channel channel, boolean lowercase)
      throws Exception {
    OutgoingMessage message = createMessage(channel);

    enqueue(type, message);
    if (lowercase) {
      jdbc.update(
          "UPDATE outbox SET channel = ? WHERE idempotency_key = ?",
          channel.name().toLowerCase(Locale.ROOT),
          key);
    }
    relay.deliverReady();
    relay.deliverReady();

    verify(registry.sender(channel)).send(message);
    verifyNoMoreInteractions(registry.sender(channel));
    verifyNoInteractions(registry.sender(otherChannel(channel)));
    assertRecord("SENT");
  }

  @Test
  void deliversMessageForTelemostThroughYandex() throws Exception {
    OutgoingMessage message = createMessage(Channel.YANDEX360);
    enqueue("EVALUATION_COMPLETED", message);
    jdbc.update("UPDATE outbox SET channel = 'telemost' WHERE idempotency_key = ?", key);

    relay.deliverReady();

    verify(registry.sender(Channel.YANDEX360)).send(message);
    assertRecord("SENT");
  }

  @ParameterizedTest
  @MethodSource("failureCases")
  void classifiesFailureThroughItsChannel(Channel channel, SendFailureKind kind) throws Exception {
    OutgoingMessage message = createMessage(channel);
    MessengerSendException failure = new MessengerSendException("test transport failure", null);
    MessengerSender sender = registry.sender(channel);
    SendErrorClassifier classifier = registry.classifier(channel);

    doThrow(failure).when(sender).send(message);
    when(classifier.classify(failure)).thenReturn(kind);
    enqueue("APPLICATION_STATUS_CHANGED", message);
    relay.deliverReady();
    relay.deliverReady();

    verify(registry.sender(channel)).send(message);
    verify(registry.classifier(channel)).classify(failure);
    verifyNoInteractions(
        registry.sender(otherChannel(channel)), registry.classifier(otherChannel(channel)));
    assertRecord(kind == SendFailureKind.PERMANENT ? "FAILED" : "PENDING");
    if (kind == SendFailureKind.TRANSIENT) {
      assertThat(
              jdbc.queryForObject(
                  "SELECT next_attempt_at > clock_timestamp() FROM outbox WHERE idempotency_key ="
                      + " ?",
                  Boolean.class,
                  key))
          .isTrue();
    }
  }

  @ParameterizedTest
  @MethodSource("deferredCases")
  void defersUnavailableChannelWithoutSpendingAttemptsAndDeliversAfterRecovery(
      Channel channel, int initialAttempts) throws Exception {
    final MessengerSender sender = registry.sender(channel);
    final SendErrorClassifier classifier = registry.classifier(channel);
    final ChannelAdapter adapter =
        adapters.stream()
            .filter(candidate -> candidate.channel() == channel)
            .findFirst()
            .orElseThrow();
    OutgoingMessage deferred = createMessage(channel);
    OutgoingMessage available = createMessage(otherChannel(channel), key + ":available");

    enqueue("DIALOG_MESSAGE", deferred);
    enqueue("APPLICATION_CREATED", available);
    jdbc.update("UPDATE outbox SET attempts = ? WHERE idempotency_key = ?", initialAttempts, key);
    when(adapter.sender()).thenThrow(new ChannelNotAvailableException("Test channel unavailable"));
    try {
      // Семь обработок превышают обычный лимит пяти попыток отправки.
      for (int processing = 0; processing < 7; processing++) {
        makeRecordReady();
        relay.deliverReady();

        assertRecord(key, "PENDING", initialAttempts);
        assertRecord(available.idempotencyKey(), "SENT", 1);
        assertThat(
                jdbc.queryForObject(
                    "SELECT next_attempt_at > clock_timestamp() FROM outbox WHERE idempotency_key ="
                        + " ?",
                    Boolean.class,
                    key))
            .isTrue();
      }
      verifyNoInteractions(sender, classifier);
    } finally {
      doReturn(sender).when(adapter).sender();
    }

    makeRecordReady();
    relay.deliverReady();
    relay.deliverReady();

    verify(sender).send(deferred);
    verify(registry.sender(otherChannel(channel))).send(available);
    verifyNoMoreInteractions(sender, registry.sender(otherChannel(channel)));
    verifyNoInteractions(classifier, registry.classifier(otherChannel(channel)));
    assertRecord(key, "SENT", initialAttempts + 1);
  }

  private void makeRecordReady() {
    jdbc.update(
        "UPDATE outbox SET next_attempt_at = clock_timestamp() - interval '1 second'"
            + " WHERE idempotency_key = ?",
        key);
  }

  private void enqueue(String type, OutgoingMessage message) {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(status -> writer.enqueue(type, message));
  }

  private OutgoingMessage createMessage(Channel channel) {
    return createMessage(channel, key);
  }

  private OutgoingMessage createMessage(Channel channel, String idempotencyKey) {
    return new OutgoingMessage(
        new Target(channel, "test-recipient"),
        "Test message",
        List.of(List.of(new Button("submit", "Отправить", "v1"))),
        idempotencyKey);
  }

  private void assertRecord(String expectedStatus) {
    assertRecord(key, expectedStatus, 1);
  }

  private void assertRecord(String idempotencyKey, String expectedStatus, int expectedAttempts) {
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM outbox WHERE idempotency_key = ?",
                String.class,
                idempotencyKey))
        .isEqualTo(expectedStatus);
    assertThat(
            jdbc.queryForObject(
                "SELECT attempts FROM outbox WHERE idempotency_key = ?",
                Integer.class,
                idempotencyKey))
        .isEqualTo(expectedAttempts);
  }

  private static Channel otherChannel(Channel channel) {
    return channel == Channel.TELEGRAM ? Channel.YANDEX360 : Channel.TELEGRAM;
  }

  private static Stream<Arguments> messageCases() {
    return Stream.of(
            "DIALOG_MESSAGE",
            "APPLICATION_CREATED",
            "APPLICATION_STATUS_CHANGED",
            "EVALUATION_COMPLETED")
        .flatMap(type ->
            Stream.of(Channel.values())
                .flatMap(channel ->
                    Stream.of(false, true)
                        .map(lowercase -> Arguments.of(type, channel, lowercase))));
  }

  private static Stream<Arguments> failureCases() {
    return Stream.of(Channel.values())
        .flatMap(channel ->
            Stream.of(SendFailureKind.values()).map(kind -> Arguments.of(channel, kind)));
  }

  private static Stream<Arguments> deferredCases() {
    return Stream.of(Channel.values())
        .flatMap(channel -> Stream.of(0, 2).map(attempts -> Arguments.of(channel, attempts)));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @EnableConfigurationProperties(AppProperties.class)
  @EntityScan(basePackageClasses = OutboxEntity.class)
  @EnableJpaRepositories(basePackageClasses = OutboxJpaRepository.class)
  @Import({
    TestcontainersConfiguration.class,
    ClockConfiguration.class,
    OutboxConfiguration.class,
    ChannelRegistry.class,
    OutboxRelay.class,
    OutboxWriter.class,
    JdbcOutboxStore.class,
    OutboxStoreAdapter.class,
    EvaluationResultService.class
  })
  static class TestApplication {

    @Bean
    ChannelAdapter telegramTestAdapter() {
      return createAdapter(Channel.TELEGRAM);
    }

    @Bean
    ChannelAdapter yandexTestAdapter() {
      return createAdapter(Channel.YANDEX360);
    }

    private static ChannelAdapter createAdapter(Channel channel) {
      ChannelAdapter adapter = mock(ChannelAdapter.class);

      when(adapter.channel()).thenReturn(channel);
      when(adapter.sender()).thenReturn(mock(MessengerSender.class));
      when(adapter.classifier()).thenReturn(mock(SendErrorClassifier.class));
      return adapter;
    }
  }
}
