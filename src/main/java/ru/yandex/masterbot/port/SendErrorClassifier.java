package ru.yandex.masterbot.port;

import java.time.Duration;
import java.util.Optional;

/** Классифицирует ошибки отправки; вызывается outbox-доставщиком после сбоя. */
public interface SendErrorClassifier {

  /**
   * Возвращает {@link SendFailureKind#TRANSIENT} для ошибки, допускающей повтор, или {@link
   * SendFailureKind#PERMANENT} для окончательного отказа.
   *
   * @param exception ошибка, полученная при отправке
   * @return категория ошибки
   * @throws NullPointerException если передано {@code null}
   */
  SendFailureKind classify(MessengerSendException exception);

  /**
   * Возвращает паузу, которую мессенджер попросил выдержать перед повтором.
   *
   * @param exception ошибка, полученная при отправке
   * @return пауза или пустое значение, если мессенджер её не указал
   */
  default Optional<Duration> retryAfter(MessengerSendException exception) {
    return Optional.empty();
  }
}
