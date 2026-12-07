package ru.yandex.masterbot.adapter.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.dialog.OutboxWriter;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;

// Заглушка, пока не влита OUT-01. Пишет сообщение в лог.
@Component
public class OutboxWriterStub implements OutboxWriter {
  private static final Logger log = LoggerFactory.getLogger(OutboxWriterStub.class);

  @Override
  public void write(OutgoingMessage message) {
    log.info(
        "Заглушка OutboxWriter: сообщение для {} ({}): {}",
        message.target().chatId(),
        message.target().channel(),
        message.text());
  }
}
