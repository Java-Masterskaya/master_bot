package ru.yandex.masterbot.adapter.nats;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.PublishOptions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.evaluation.EvaluationRequest;
import ru.yandex.masterbot.application.outbox.OutboxEvent;
import ru.yandex.masterbot.application.outbox.OutboxHandler;
import ru.yandex.masterbot.port.SendFailureKind;

/** Публикует задания оценки в NATS JetStream. */
@Component
@ConditionalOnProperty(name = "app.nats.enabled", havingValue = "true", matchIfMissing = true)
public class EvaluationRequestedOutboxHandler implements OutboxHandler {

  private static final String EVENT_TYPE = "evaluation.requested";
  private static final String SUBJECT = "eval.requests.v1";
  private static final String SCHEMA_VERSION_PATTERN = "^1\\.\\d+$";
  private static final int MAX_TEXT_LENGTH = 100_000;

  private final JetStream jetStream;
  private final ObjectMapper objectMapper;

  public EvaluationRequestedOutboxHandler(JetStream jetStream, ObjectMapper objectMapper) {
    this.jetStream = jetStream;
    this.objectMapper = objectMapper;
  }

  @Override
  public String eventType() {
    return EVENT_TYPE;
  }

  @Override
  public void deliver(OutboxEvent event) throws DeliveryException {
    EvaluationRequest request = readRequest(event);

    try {
      jetStream.publish(
          SUBJECT,
          event.payloadJson().getBytes(StandardCharsets.UTF_8),
          PublishOptions.builder().messageId(request.jobId().toString()).build());
    } catch (IOException | JetStreamApiException | IllegalStateException exception) {
      throw new DeliveryException(
          SendFailureKind.TRANSIENT, "Failed to publish evaluation request", exception);
    }
  }

  private EvaluationRequest readRequest(OutboxEvent event) throws DeliveryException {
    if (event.payloadJson() == null || event.payloadJson().isBlank()) {
      throw permanentError("Evaluation request payload is empty", null);
    }

    try {
      EvaluationRequest request =
          objectMapper.readValue(event.payloadJson(), EvaluationRequest.class);

      if (request.schemaVersion() == null
          || !request.schemaVersion().matches(SCHEMA_VERSION_PATTERN)
          || request.jobId() == null
          || request.applicationId() == null
          || request.text() == null
          || request.text().isBlank()
          || request.text().length() > MAX_TEXT_LENGTH) {
        throw permanentError("Evaluation request payload is invalid", null);
      }

      return request;
    } catch (JsonProcessingException exception) {
      throw permanentError("Cannot deserialize evaluation request payload", exception);
    }
  }

  private DeliveryException permanentError(String message, Throwable cause) {
    return new DeliveryException(SendFailureKind.PERMANENT, message, cause);
  }
}
