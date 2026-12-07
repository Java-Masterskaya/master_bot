package ru.yandex.masterbot.application.dialog;

import ru.yandex.masterbot.domain.channel.OutgoingMessage;

// заглушка
public interface OutboxWriter {
  void write(OutgoingMessage message);
}
