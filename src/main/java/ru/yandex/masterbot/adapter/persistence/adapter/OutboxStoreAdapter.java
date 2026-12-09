package ru.yandex.masterbot.adapter.persistence.adapter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.intake.OutboxStore;
import ru.yandex.masterbot.domain.channel.Button;

@Repository
public class OutboxStoreAdapter implements OutboxStore {

  private final OutboxJpaRepository repository;
  private final ObjectMapper objectMapper;

  public OutboxStoreAdapter(OutboxJpaRepository repository, ObjectMapper objectMapper) {
    this.repository = repository;
    this.objectMapper = objectMapper;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void save(
      String eventType, String channel, String recipient, String text, String idempotencyKey) {
    save(eventType, channel, recipient, text, List.of(), idempotencyKey);
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void save(
      String eventType,
      String channel,
      String recipient,
      String text,
      List<List<Button>> buttons,
      String idempotencyKey) {

    Objects.requireNonNull(eventType, "eventType must not be null");
    Objects.requireNonNull(channel, "channel must not be null");
    Objects.requireNonNull(recipient, "recipient must not be null");
    Objects.requireNonNull(text, "text must not be null");
    Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");

    if (idempotencyKey.isBlank()) {
      throw new IllegalArgumentException("idempotencyKey must not be blank");
    }

    String buttonsJson = serializeButtons(buttons);

    repository.insertIfAbsent(
        UUID.randomUUID(), eventType, channel, recipient, text, buttonsJson, idempotencyKey);
  }

  private String serializeButtons(List<List<Button>> buttons) {
    try {
      List<List<Button>> safeButtons =
          buttons == null ? List.of() : buttons.stream().map(List::copyOf).toList();

      return objectMapper.writeValueAsString(safeButtons);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Не удалось сериализовать кнопки Outbox", exception);
    }
  }
}
