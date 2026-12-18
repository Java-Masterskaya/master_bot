package ru.yandex.masterbot.adapter.persistence.adapter;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.intake.OutboxStore;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.port.NotificationOutbox;

/** Мост к текущему хранилищу до подключения writer из OUT-01. */
@Component
public class NotificationOutboxAdapter implements NotificationOutbox {
  private final OutboxStore store;

  public NotificationOutboxAdapter(OutboxStore store) {
    this.store = store;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void enqueue(String eventType, OutgoingMessage message) {
    store.save(
        eventType,
        message.target().channel().name(),
        message.target().chatId(),
        message.text(),
        message.buttons(),
        message.idempotencyKey());
  }
}
