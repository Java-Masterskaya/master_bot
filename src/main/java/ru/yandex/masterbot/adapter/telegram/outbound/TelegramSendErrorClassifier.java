package ru.yandex.masterbot.adapter.telegram.outbound;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;

/** Классифицирует ошибки отправки Telegram. */
public final class TelegramSendErrorClassifier implements SendErrorClassifier {

  @Override
  public SendFailureKind classify(MessengerSendException exception) {
    Objects.requireNonNull(exception, "exception");

    TelegramApiException telegramException = findTelegramException(exception);
    if (telegramException == null) {
      return SendFailureKind.TRANSIENT;
    }

    if (telegramException.getKind() == TelegramApiException.Kind.TRANSPORT
        || telegramException.getKind() == TelegramApiException.Kind.INVALID_RESPONSE) {
      return SendFailureKind.TRANSIENT;
    }

    Integer status = telegramException.getHttpStatus();
    if (status == null) {
      return SendFailureKind.TRANSIENT;
    }

    if (status == 429 || status >= 500) {
      return SendFailureKind.TRANSIENT;
    }

    if (status == 403 || (status >= 400 && status < 500)) {
      return SendFailureKind.PERMANENT;
    }

    return SendFailureKind.TRANSIENT;
  }

  @Override
  public Optional<Duration> retryAfter(MessengerSendException exception) {
    return Optional.ofNullable(findTelegramException(exception))
        .map(TelegramApiException::getRetryAfter)
        .map(Duration::ofSeconds);
  }

  private TelegramApiException findTelegramException(Throwable exception) {
    Throwable current = exception;
    while (current != null) {
      if (current instanceof TelegramApiException telegramException) {
        return telegramException;
      }
      current = current.getCause();
    }
    return null;
  }
}
