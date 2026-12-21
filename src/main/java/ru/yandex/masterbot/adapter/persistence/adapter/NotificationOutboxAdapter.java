package ru.yandex.masterbot.adapter.persistence.adapter;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.outbox.OutboxWriter;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.port.NotificationOutbox;

/** Записывает уведомления через общий outbox writer. */
@Component
public class NotificationOutboxAdapter implements NotificationOutbox {
  private final OutboxWriter writer;

  public NotificationOutboxAdapter(OutboxWriter writer) {
    this.writer = writer;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void enqueue(String eventType, OutgoingMessage message) {
    writer.enqueue(eventType, message);
  }
}
