package ru.yandex.masterbot.adapter.common;

import java.util.Objects;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;

/**
 * Временная заглушка отправителя сообщений.
 *
 * <p>Используется до реализации отправки сообщений в соответствующих адаптерах мессенджеров.
 */
public class MessengerSenderStub implements MessengerSender {

  @Override
  public void send(OutgoingMessage message) throws MessengerSendException {
    Objects.requireNonNull(message, "сообщение не должно быть null");

    throw new MessengerSendException("Отправка сообщений пока не реализована", null);
  }
}
