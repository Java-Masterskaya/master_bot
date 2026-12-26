package ru.yandex.masterbot.application.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Transactional
@Import(OutboxRelayIntegrationTest.Handlers.class)
@TestPropertySource(properties = "app.outbox.delay=PT1H")
class OutboxRelayIntegrationTest extends AbstractIntegrationTest {

  private static final String EVENT = "TEST_MESSAGE";
  private static final OutgoingMessage MESSAGE =
      new OutgoingMessage(
          new Target(Channel.YANDEX360, "chat"),
          "Test",
          List.of(List.of(new Button("answer", "Confirm", "id"))),
          "test-message");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private OutboxRelay relay;
  @Autowired private OutboxWriter writer;
  @MockitoBean private MessengerSender sender;
  @MockitoBean private ChannelRegistry registry;

  @BeforeEach
  void configureChannel() {
    when(registry.sender(Channel.YANDEX360)).thenReturn(sender);
    when(registry.classifier(Channel.YANDEX360))
        .thenReturn(error ->
            "temporary".equals(error.getMessage())
                ? SendFailureKind.TRANSIENT
                : SendFailureKind.PERMANENT);
  }

  @Test
  void retriesTransientFailureAndSendsAfterRecovery() throws Exception {
    doThrow(new MessengerSendException("temporary", null)).doNothing().when(sender).send(MESSAGE);
    assertThat(writer.enqueue(EVENT, MESSAGE)).isTrue();
    assertThat(writer.enqueue(EVENT, MESSAGE)).isFalse();

    relay.deliverReady();
    assertThat(status()).isEqualTo("PENDING");
    assertThat(attempts()).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT next_attempt_at > clock_timestamp() FROM outbox WHERE idempotency_key = ?",
                Boolean.class,
                MESSAGE.idempotencyKey()))
        .isTrue();
    relay.deliverReady();
    verify(sender).send(MESSAGE);

    jdbc.update(
        "UPDATE outbox SET next_attempt_at = now() WHERE idempotency_key = ?",
        MESSAGE.idempotencyKey());
    relay.deliverReady();

    assertThat(status()).isEqualTo("SENT");
    assertThat(attempts()).isEqualTo(2);
    verify(sender, times(2)).send(MESSAGE);
  }

  @Test
  void keepsRetryingLongOutageAndSendsOnceAfterRecovery() throws Exception {
    doThrow(new MessengerSendException("temporary", null)).doNothing().when(sender).send(MESSAGE);
    writer.enqueue(EVENT, MESSAGE);
    simulatePreviousAttempts(20, "23 hours");

    relay.deliverReady();

    assertThat(status()).isEqualTo("PENDING");
    assertThat(attempts()).isEqualTo(21);

    simulatePreviousAttempts(21, "23 hours");
    relay.deliverReady();
    relay.deliverReady();

    assertThat(status()).isEqualTo("SENT");
    verify(sender, times(2)).send(MESSAGE);
  }

  @Test
  void waitsNoLongerThanFiveMinutesBetweenAttempts() throws Exception {
    doThrow(new MessengerSendException("temporary", null)).when(sender).send(MESSAGE);
    writer.enqueue(EVENT, MESSAGE);
    simulatePreviousAttempts(20, "1 hour");

    relay.deliverReady();

    assertThat(status()).isEqualTo("PENDING");
    assertThat(secondsUntilNextAttempt()).isBetween(290.0, 301.0);
  }

  @Test
  void failsTransientEventAfterTwentyFourHours() throws Exception {
    doThrow(new MessengerSendException("temporary", null)).when(sender).send(MESSAGE);
    writer.enqueue(EVENT, MESSAGE);
    simulatePreviousAttempts(20, "25 hours");

    relay.deliverReady();

    assertThat(status()).isEqualTo("FAILED");
  }

  @Test
  void retriesEventThatWaitedForDisabledChannelLongerThanMaxAge() throws Exception {
    doThrow(new MessengerSendException("temporary", null)).when(sender).send(MESSAGE);
    writer.enqueue(EVENT, MESSAGE);
    simulatePreviousAttempts(0, "48 hours");

    relay.deliverReady();

    assertThat(status()).isEqualTo("PENDING");
  }

  @Test
  void waitsAsLongAsMessengerAsked() throws Exception {
    SendErrorClassifier classifier = mock(SendErrorClassifier.class);
    when(classifier.classify(any())).thenReturn(SendFailureKind.TRANSIENT);
    when(classifier.retryAfter(any())).thenReturn(Optional.of(Duration.ofMinutes(10)));
    when(registry.classifier(Channel.YANDEX360)).thenReturn(classifier);
    doThrow(new MessengerSendException("flood", null)).when(sender).send(MESSAGE);
    writer.enqueue(EVENT, MESSAGE);

    relay.deliverReady();

    assertThat(status()).isEqualTo("PENDING");
    assertThat(secondsUntilNextAttempt()).isBetween(595.0, 602.0);
  }

  @Test
  @ExtendWith(OutputCaptureExtension.class)
  void warnsOnceAboutMessageForUnavailableChannel(CapturedOutput output) {
    when(registry.sender(Channel.YANDEX360))
        .thenThrow(new ChannelNotAvailableException("disabled"));
    writer.enqueue(EVENT, MESSAGE);

    relay.deliverReady();
    jdbc.update("UPDATE outbox SET next_attempt_at = now()");
    relay.deliverReady();

    assertThat(status()).isEqualTo("PENDING");
    assertThat(output.getAll()).containsOnlyOnce("Outbox event deferred");
  }

  private void simulatePreviousAttempts(int attempts, String age) {
    jdbc.update(
        """
        UPDATE outbox SET attempts = ?, next_attempt_at = now(), created_at = now() - ?::interval
        WHERE idempotency_key = ?
        """,
        attempts,
        age,
        MESSAGE.idempotencyKey());
  }

  private double secondsUntilNextAttempt() {
    return jdbc.queryForObject(
        """
        SELECT EXTRACT(EPOCH FROM next_attempt_at - clock_timestamp())
        FROM outbox WHERE idempotency_key = ?
        """,
        Double.class,
        MESSAGE.idempotencyKey());
  }

  @Test
  void marksPermanentFailureWithoutRetry() throws Exception {
    doThrow(new MessengerSendException("permanent", null)).when(sender).send(MESSAGE);
    writer.enqueue(EVENT, MESSAGE);

    relay.deliverReady();
    relay.deliverReady();

    assertThat(status()).isEqualTo("FAILED");
    assertThat(attempts()).isEqualTo(1);
    verify(sender).send(MESSAGE);
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void rejectsEnqueueOutsideBusinessTransaction() {
    assertThatThrownBy(() -> writer.enqueue(EVENT, MESSAGE))
        .isInstanceOf(IllegalTransactionStateException.class);
  }

  private String status() {
    return jdbc.queryForObject(
        "SELECT status FROM outbox WHERE idempotency_key = ?",
        String.class,
        MESSAGE.idempotencyKey());
  }

  private int attempts() {
    return Optional.ofNullable(
            jdbc.query(
                "SELECT attempts FROM outbox WHERE idempotency_key = ?",
                rs -> rs.next() ? rs.getInt("attempts") : null,
                MESSAGE.idempotencyKey()))
        .orElse(0);
  }

  @Test
  void storesPayloadEventWithoutMessengerFieldsAndPreventsDuplicates() {
    Map<String, Object> payload =
        Map.of(
            "schemaVersion", "1.0",
            "jobId", "00000000-0000-0000-0000-000000000001",
            "applicationId", "00000000-0000-0000-0000-000000000002",
            "text", "Описание проекта");

    assertThat(writer.enqueuePayload("TEST_PAYLOAD", payload, "test-payload")).isTrue();
    assertThat(writer.enqueuePayload("TEST_PAYLOAD", payload, "test-payload")).isFalse();

    assertThat(
            jdbc.queryForObject(
                "SELECT payload ->> 'jobId' FROM outbox WHERE idempotency_key = ?",
                String.class,
                "test-payload"))
        .isEqualTo("00000000-0000-0000-0000-000000000001");

    assertThat(
            jdbc.queryForObject(
                """
                SELECT channel IS NULL
                   AND recipient IS NULL
                   AND text IS NULL
                   AND jsonb_typeof(payload) = 'object'
                FROM outbox
                WHERE idempotency_key = ?
                """,
                Boolean.class,
                "test-payload"))
        .isTrue();
  }

  @TestConfiguration
  static class Handlers {
    @Bean
    OutboxHandler testHandler(ChannelRegistry registry, ObjectMapper mapper) {
      return new OutboxMessageHandler(EVENT, registry, mapper);
    }
  }
}
