package ru.yandex.masterbot.adapter.telegram.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.port.MessengerSendException;

class TelegramSendErrorClassifierTest {

  private final TelegramSendErrorClassifier classifier = new TelegramSendErrorClassifier();

  @Test
  void passesRetryAfterFromTelegram() {
    assertThat(classifier.retryAfter(failure(37))).contains(Duration.ofSeconds(37));
  }

  @Test
  void hasNoRetryAfterWhenTelegramDidNotSendIt() {
    assertThat(classifier.retryAfter(failure(null))).isEmpty();
  }

  private static MessengerSendException failure(Integer retryAfter) {
    return new MessengerSendException(
        "failed",
        new TelegramApiException(
            TelegramApiException.Kind.API, 429, 429, "Too Many Requests", retryAfter));
  }
}
