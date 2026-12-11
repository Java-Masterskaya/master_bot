package ru.yandex.masterbot.adapter.telegram.outbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.SendFailureKind;

@WireMockTest
class TelegramSenderTest {
  private static final String TOKEN = "123:test-secret";
  private static final String PREFIX = "/bot" + TOKEN;

  private WireMockRuntimeInfo wireMock;
  private TelegramSender sender;
  private TelegramSendErrorClassifier classifier;

  @BeforeEach
  void setUp(WireMockRuntimeInfo runtimeInfo) {
    wireMock = runtimeInfo;

    TelegramClient client =
        new TelegramClient(
            wireMock.getHttpBaseUrl(),
            TOKEN,
            new ObjectMapper(),
            Duration.ofSeconds(1),
            Duration.ofSeconds(2),
            Duration.ofSeconds(35));

    sender = new TelegramSender(client, new TelegramRateLimiter());
    classifier = new TelegramSendErrorClassifier();
  }

  @Test
  void sendsMessageWithInlineKeyboard() throws MessengerSendException {
    stubSentMessage();

    OutgoingMessage message =
        new OutgoingMessage(
            new Target(Channel.TELEGRAM, "-100123"),
            "Привет",
            List.of(
                List.of(new Button("submit", "Отправить", "submit-token")),
                List.of(new Button("cancel", "Отмена", "cancel-token"))),
            "idempotency-key");

    sender.send(message);

    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/sendMessage"))
                .withRequestBody(
                    equalToJson(
                        """
                        {
                          "chat_id":"-100123",
                          "text":"Привет",
                          "reply_markup":{"inline_keyboard":[
                            [{"text":"Отправить","callback_data":"submit-token"}],
                            [{"text":"Отмена","callback_data":"cancel-token"}]
                          ]}
                        }
                        """)));
  }

  @Test
  void sendsMessageWithoutKeyboard() throws MessengerSendException {
    stubSentMessage();

    sender.send(
        new OutgoingMessage(
            new Target(Channel.TELEGRAM, "-100123"), "Обычный текст", List.of(), null));

    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/sendMessage"))
                .withRequestBody(
                    equalToJson(
                        """
                        {"chat_id":"-100123","text":"Обычный текст"}
                        """)));
  }

  @Test
  void classifiesBlockedBotAsPermanentFailure() {
    stubApiError(403, "Forbidden: bot was blocked by the user");

    MessengerSendException failure =
        catchThrowableOfType(() -> sender.send(message()), MessengerSendException.class);

    assertThat(failure.getCause()).isInstanceOf(TelegramApiException.class);
    assertThat(classifier.classify(failure)).isEqualTo(SendFailureKind.PERMANENT);
  }

  @Test
  void classifiesTooManyRequestsAsTransientFailure() {
    stubApiError(429, "Too Many Requests");

    MessengerSendException failure =
        catchThrowableOfType(() -> sender.send(message()), MessengerSendException.class);

    assertThat(failure.getCause()).isInstanceOf(TelegramApiException.class);
    assertThat(((TelegramApiException) failure.getCause()).getRetryAfter()).isEqualTo(12);
    assertThat(classifier.classify(failure)).isEqualTo(SendFailureKind.TRANSIENT);
  }

  @Test
  void classifiesServerErrorAsTransientFailure() {
    stubApiError(503, "Service Unavailable");

    MessengerSendException failure =
        catchThrowableOfType(() -> sender.send(message()), MessengerSendException.class);

    assertThat(classifier.classify(failure)).isEqualTo(SendFailureKind.TRANSIENT);
  }

  private OutgoingMessage message() {
    return new OutgoingMessage(new Target(Channel.TELEGRAM, "-100123"), "Привет", List.of(), null);
  }

  private void stubSentMessage() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/sendMessage")
                .willReturn(
                    okJson(
                        """
                        {"ok":true,"result":{"message_id":7,"date":1,
                        "chat":{"id":-100123,"type":"supergroup"},"text":"Привет"}}
                        """)));
  }

  private void stubApiError(int status, String description) {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/sendMessage")
                .willReturn(
                    aResponse()
                        .withStatus(status)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                            """
                            {"ok":false,"error_code":%d,"description":"%s",
                            "parameters":{"retry_after":12}}
                            """
                                .formatted(status, description))));
  }
}
