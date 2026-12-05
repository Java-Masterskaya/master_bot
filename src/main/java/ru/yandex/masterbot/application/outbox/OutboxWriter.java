package ru.yandex.masterbot.application.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;

/** Ставит сообщение в очередь в транзакции вызывающего сценария. */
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
    String key = message.idempotencyKey();
    if (key == null || key.isBlank()) {
      throw new IllegalArgumentException("Outbox idempotency key is required");
    }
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
}
