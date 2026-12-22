package ru.yandex.masterbot.application.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;

/** Ставит исходящие сообщения и события в очередь в транзакции вызывающего сценария. */
@Service
public class OutboxWriter {

  private final OutboxStore store;
  private final ObjectMapper objectMapper;

  public OutboxWriter(OutboxStore store, ObjectMapper objectMapper) {
    this.store = store;
    this.objectMapper = objectMapper;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean enqueue(String eventType, OutgoingMessage message) {
    String key = requireIdempotencyKey(message.idempotencyKey());

    try {
      return store.insert(
          eventType,
          message.target().channel().name(),
          message.target().chatId(),
          message.text(),
          objectMapper.writeValueAsString(message.buttons()),
          key);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Cannot serialize outbox buttons", e);
    }
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean enqueuePayload(String eventType, Object payload, String idempotencyKey) {
    String key = requireIdempotencyKey(idempotencyKey);

    try {
      return store.insertPayload(eventType, objectMapper.writeValueAsString(payload), key);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Cannot serialize outbox payload", e);
    }
  }

  private String requireIdempotencyKey(String key) {
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException("Outbox idempotency key is required");
    }
    return key;
  }
}
