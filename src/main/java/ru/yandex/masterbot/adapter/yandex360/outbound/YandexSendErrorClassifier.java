package ru.yandex.masterbot.adapter.yandex360.outbound;

import java.util.Locale;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.yandex360.exception.YandexApiException;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.SendFailureKind;

/** Классифицирует ошибки отправки сообщений через Яндекс 360. */
@Component("yandexSendErrorClassifier")
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexSendErrorClassifier implements SendErrorClassifier {

  @Override
  public SendFailureKind classify(MessengerSendException exception) {
    Objects.requireNonNull(exception, "ошибка отправки не должна быть null");

    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof YandexApiException apiException) {
        Integer statusCode = apiException.getStatusCode();

        if (statusCode != null) {
          if (statusCode == 429 || (statusCode >= 500 && statusCode < 600)) {
            return SendFailureKind.TRANSIENT;
          }

          if (statusCode >= 400 && statusCode < 500) {
            return SendFailureKind.PERMANENT;
          }
        }
      }

      String message = cause.getMessage();
      if (message != null && isPermanentMessage(message)) {
        return SendFailureKind.PERMANENT;
      }
    }

    return SendFailureKind.TRANSIENT;
  }

  private boolean isPermanentMessage(String message) {
    String normalized = message.toLowerCase(Locale.ROOT);

    return normalized.contains("bot is not a member of the chat")
        || normalized.contains("user is not a member of the organization")
        || normalized.contains("user is outside the organization")
        || normalized.contains("outside organization")
        || normalized.contains("private message is forbidden")
        || normalized.contains("private messages are forbidden")
        || normalized.contains("private messaging is disabled")
        || normalized.contains("личные сообщения запрещены")
        || normalized.contains("личка запрещена")
        || normalized.contains("пользователь вне организации");
  }
}
