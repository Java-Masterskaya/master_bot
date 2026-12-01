package ru.yandex.masterbot.application.outbox;

import ru.yandex.masterbot.port.SendFailureKind;

/** Доставляет события одного типа во внешнюю систему. */
public interface OutboxHandler {

  String eventType();

  void deliver(OutboxEvent event) throws DeliveryException;

  /** Ошибка доставки с решением о возможности повтора. */
  class DeliveryException extends Exception {
    private final SendFailureKind kind;

    public DeliveryException(SendFailureKind kind, String message, Throwable cause) {
      super(message, cause);
      this.kind = kind;
    }

    public SendFailureKind kind() {
      return kind;
    }
  }
}
