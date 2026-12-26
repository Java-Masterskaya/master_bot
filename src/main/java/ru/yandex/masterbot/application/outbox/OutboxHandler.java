package ru.yandex.masterbot.application.outbox;

import java.time.Duration;
import java.util.Optional;
import ru.yandex.masterbot.port.SendFailureKind;

/** Доставляет события одного типа во внешнюю систему. */
public interface OutboxHandler {

  String eventType();

  void deliver(OutboxEvent event) throws DeliveryException, DeliveryDeferredException;

  /** Доставка не начиналась: событие нужно отложить без расходования попытки. */
  class DeliveryDeferredException extends Exception {

    public DeliveryDeferredException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** Ошибка доставки с решением о возможности повтора. */
  class DeliveryException extends Exception {
    private final SendFailureKind kind;
    private final Duration retryAfter;

    public DeliveryException(SendFailureKind kind, String message, Throwable cause) {
      this(kind, null, message, cause);
    }

    public DeliveryException(
        SendFailureKind kind, Duration retryAfter, String message, Throwable cause) {
      super(message, cause);
      this.kind = kind;
      this.retryAfter = retryAfter;
    }

    public SendFailureKind kind() {
      return kind;
    }

    /** Пауза, которую попросила внешняя система. */
    public Optional<Duration> retryAfter() {
      return Optional.ofNullable(retryAfter);
    }
  }
}
