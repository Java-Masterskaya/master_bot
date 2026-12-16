package ru.yandex.masterbot.adapter.yandex360.outbound;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.adapter.yandex360.exception.YandexApiException;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.SendFailureKind;

class YandexSendErrorClassifierTest {

  private final YandexSendErrorClassifier classifier = new YandexSendErrorClassifier();

  @Test
  void classifiesBotNotMemberAsPermanent() {
    MessengerSendException exception =
        new MessengerSendException(
            "Yandex send failed", new YandexApiException(null, "Bot is not a member of the chat"));

    assertEquals(SendFailureKind.PERMANENT, classifier.classify(exception));
  }

  @Test
  void classifiesForbiddenHttpStatusAsPermanent() {
    MessengerSendException exception =
        new MessengerSendException("Yandex send failed", new YandexApiException(403, "Forbidden"));

    assertEquals(SendFailureKind.PERMANENT, classifier.classify(exception));
  }

  @Test
  void classifiesUserOutsideOrganizationAsPermanent() {
    MessengerSendException exception =
        new MessengerSendException(
            "Yandex send failed", new YandexApiException(null, "User is outside the organization"));

    assertEquals(SendFailureKind.PERMANENT, classifier.classify(exception));
  }

  @Test
  void classifiesForbiddenPrivateMessagesAsPermanent() {
    MessengerSendException exception =
        new MessengerSendException(
            "Yandex send failed", new YandexApiException(null, "Private messages are forbidden"));

    assertEquals(SendFailureKind.PERMANENT, classifier.classify(exception));
  }

  @Test
  void classifiesUnknownErrorsAsTransient() {
    MessengerSendException exception =
        new MessengerSendException("Yandex send failed", new IllegalStateException("Timeout"));

    assertEquals(SendFailureKind.TRANSIENT, classifier.classify(exception));
  }
}
