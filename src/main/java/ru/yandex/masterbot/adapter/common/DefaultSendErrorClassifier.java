package ru.yandex.masterbot.adapter.common;

import java.util.Objects;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;

/**
 * Базовая реализация классификатора ошибок отправки.
 *
 * <p>Неизвестные ошибки считаются временными, чтобы Outbox-доставщик мог повторить отправку
 * сообщения.
 */
public class DefaultSendErrorClassifier implements SendErrorClassifier {

  @Override
  public SendFailureKind classify(MessengerSendException exception) {
    Objects.requireNonNull(exception, "ошибка отправки не должна быть null");

    // Пока адаптер не предоставляет дополнительной информации
    // о характере ошибки, допускаем повторную отправку.
    return SendFailureKind.TRANSIENT;
  }
}
