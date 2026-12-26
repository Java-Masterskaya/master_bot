package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.nats.client.JetStream;
import io.nats.client.PublishOptions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ru.yandex.masterbot.application.outbox.OutboxEvent;
import ru.yandex.masterbot.application.outbox.OutboxHandler.DeliveryException;
import ru.yandex.masterbot.port.SendFailureKind;

class EvaluationRequestedOutboxHandlerTest {

  private static final UUID JOB_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID APPLICATION_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000002");

  private JetStream jetStream;
  private EvaluationRequestedOutboxHandler handler;

  @BeforeEach
  void setUp() throws Exception {
    jetStream = mock(JetStream.class);
    NatsConnector connector = mock(NatsConnector.class);
    when(connector.jetStream()).thenReturn(jetStream);
    handler = new EvaluationRequestedOutboxHandler(connector, new ObjectMapper());
  }

  @Test
  void publishesEvaluationRequestWithJobIdAsMessageId() throws Exception {
    OutboxEvent event = event(validPayload());

    handler.deliver(event);

    ArgumentCaptor<PublishOptions> optionsCaptor = ArgumentCaptor.forClass(PublishOptions.class);

    verify(jetStream)
        .publish(
            eq("eval.requests.v1"),
            eq(event.payloadJson().getBytes(StandardCharsets.UTF_8)),
            optionsCaptor.capture());

    assertThat(optionsCaptor.getValue().getMessageId()).isEqualTo(JOB_ID.toString());
  }

  @Test
  void classifiesNatsConnectionFailureAsTransient() throws Exception {
    doThrow(new IOException("NATS unavailable"))
        .when(jetStream)
        .publish(eq("eval.requests.v1"), any(byte[].class), any(PublishOptions.class));

    assertThatThrownBy(() -> handler.deliver(event(validPayload())))
        .isInstanceOf(DeliveryException.class)
        .satisfies(exception ->
            assertThat(((DeliveryException) exception).kind())
                .isEqualTo(SendFailureKind.TRANSIENT));
  }

  @Test
  void rejectsMalformedPayloadAsPermanentFailure() {
    assertThatThrownBy(() -> handler.deliver(event("{invalid-json")))
        .isInstanceOf(DeliveryException.class)
        .satisfies(exception ->
            assertThat(((DeliveryException) exception).kind())
                .isEqualTo(SendFailureKind.PERMANENT));

    verifyNoInteractions(jetStream);
  }

  @Test
  void rejectsPayloadWithoutJobIdAsPermanentFailure() {
    String payload =
        """
        {
          "schemaVersion": "1.0",
          "applicationId": "%s",
          "text": "Описание проекта"
        }
        """
            .formatted(APPLICATION_ID);

    assertThatThrownBy(() -> handler.deliver(event(payload)))
        .isInstanceOf(DeliveryException.class)
        .satisfies(exception ->
            assertThat(((DeliveryException) exception).kind())
                .isEqualTo(SendFailureKind.PERMANENT));

    verifyNoInteractions(jetStream);
  }

  @Test
  void rejectsPayloadWithUnsupportedSchemaVersion() {
    String payload =
        """
        {
          "schemaVersion": "2.0",
          "jobId": "%s",
          "applicationId": "%s",
          "text": "Описание проекта"
        }
        """
            .formatted(JOB_ID, APPLICATION_ID);

    assertThatThrownBy(() -> handler.deliver(event(payload)))
        .isInstanceOf(DeliveryException.class)
        .satisfies(exception ->
            assertThat(((DeliveryException) exception).kind())
                .isEqualTo(SendFailureKind.PERMANENT));

    verifyNoInteractions(jetStream);
  }

  @Test
  void rejectsEmptyPayload() {
    assertThatThrownBy(() -> handler.deliver(event(" ")))
        .isInstanceOf(DeliveryException.class)
        .satisfies(exception ->
            assertThat(((DeliveryException) exception).kind())
                .isEqualTo(SendFailureKind.PERMANENT));

    verifyNoInteractions(jetStream);
  }

  private static OutboxEvent event(String payload) {
    return new OutboxEvent(
        UUID.randomUUID(),
        "evaluation.requested",
        null,
        null,
        null,
        null,
        "evaluation.requested:" + JOB_ID,
        0,
        payload,
        Instant.EPOCH,
        null);
  }

  private static String validPayload() {
    return """
    {
      "schemaVersion": "1.0",
      "jobId": "%s",
      "applicationId": "%s",
      "text": "Описание проекта"
    }
    """
        .formatted(JOB_ID, APPLICATION_ID);
  }
}
