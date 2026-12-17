package ru.yandex.masterbot.adapter.telegram.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramBotFullInfo;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardButton;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardMarkup;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramMessage;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;

@WireMockTest
class TelegramClientTest {
  private static final String TOKEN = "123:test-secret";
  private static final String PREFIX = "/bot" + TOKEN;
  private TelegramClient client;
  private WireMockRuntimeInfo wireMock;

  @BeforeEach
  void setUp(WireMockRuntimeInfo runtimeInfo) {
    wireMock = runtimeInfo;
    client = createClient(Duration.ofSeconds(2));
  }

  @Test
  void setsWebhookWithSameUpdateTypesAsPollingAndPreservesPendingUpdates() {
    wireMock
        .getWireMock()
        .register(post(PREFIX + "/setWebhook").willReturn(okJson("{\"ok\":true,\"result\":true}")));
    client.setWebhook("https://example.org/hook", "webhook-secret");
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/setWebhook"))
                .withRequestBody(
                    equalToJson(
                        """
                        {"url":"https://example.org/hook","secret_token":"webhook-secret",
                         "max_connections":1,"allowed_updates":["message","callback_query"],
                         "drop_pending_updates":false}
                        """)));
  }

  @Test
  void deletesWebhookWithoutDroppingPendingUpdates() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/deleteWebhook").willReturn(okJson("{\"ok\":true,\"result\":true}")));
    client.deleteWebhook();
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/deleteWebhook"))
                .withRequestBody(equalToJson("{\"drop_pending_updates\":false}")));
  }

  @Test
  void doesNotExposeWebhookSecretFromApiError() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/setWebhook")
                .willReturn(
                    okJson(
                        "{\"ok\":false,\"error_code\":400,\"description\":\"webhook-secret\"}")));
    TelegramApiException error =
        catchThrowableOfType(
            () -> client.setWebhook("https://example.org/hook", "webhook-secret"),
            TelegramApiException.class);
    assertThat(error).hasMessage("Telegram webhook setup failed").hasNoCause();
  }

  @ParameterizedTest
  @ValueSource(strings = {"setWebhook", "deleteWebhook"})
  void rejectsFalseSetupResult(String method) {
    wireMock
        .getWireMock()
        .register(post(PREFIX + "/" + method).willReturn(okJson("{\"ok\":true,\"result\":false}")));
    TelegramApiException error =
        catchThrowableOfType(
            () -> {
              if (method.equals("setWebhook")) {
                client.setWebhook("https://example.org/hook", "webhook-secret");
              } else {
                client.deleteWebhook();
              }
            },
            TelegramApiException.class);
    assertThat(error.getKind()).isEqualTo(TelegramApiException.Kind.INVALID_RESPONSE);
  }

  @Test
  void getsBotFullInfo() {
    wireMock
        .getWireMock()
        .register(
            get(PREFIX + "/getMe")
                .willReturn(
                    okJson(
                        """
                        {"ok":true,"result":{"id":4500000000,"is_bot":true,
                        "first_name":"Bot","username":"test_bot","can_join_groups":true}}
                        """)));

    TelegramBotFullInfo bot = client.getMe();

    assertThat(bot.id()).isEqualTo(4500000000L);
    assertThat(bot.isBot()).isTrue();
    assertThat(bot.username()).isEqualTo("test_bot");
    wireMock.getWireMock().verifyThat(getRequestedFor(urlEqualTo(PREFIX + "/getMe")));
  }

  @Test
  void getsUpdatesWithoutOffsetAndPreservesOptionalData() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/getUpdates")
                .willReturn(
                    okJson(
                        """
                        {"ok":true,"result":[
                          {"update_id":1,"message":{"message_id":10,"date":1,
                            "from":{"id":4500000000,"is_bot":false,"first_name":"Анна"},
                            "chat":{"id":4500000000,"type":"private"},"text":"Привет"}},
                          {"update_id":2,"callback_query":{"id":"callback-1",
                            "from":{"id":4500000000,"is_bot":false,"first_name":"Анна"},
                            "message":{"message_id":10,"date":0,
                              "chat":{"id":4500000000,"type":"private"}},"data":"token"}},
                          {"update_id":3,"message":{"message_id":11,"date":1,
                            "chat":{"id":4500000000,"type":"private"},"sticker":{"file_id":"s"}}},
                          {"update_id":4,"message":{"message_id":12,"date":1,
                            "chat":{"id":4500000000,"type":"private"},"document":{"file_id":"d"}}},
                          {"update_id":5,"callback_query":{"id":"inline-callback",
                            "from":{"id":1,"is_bot":false,"first_name":"A"},
                            "inline_message_id":"inline","game_short_name":"game"}},
                          {"update_id":6,"edited_message":{"message_id":1}}
                        ]}
                        """)));

    List<TelegramUpdate> updates = client.getUpdates(null);

    assertThat(updates).hasSize(6);
    assertThat(updates.get(0).message().from().id()).isEqualTo(4500000000L);
    assertThat(updates.get(0).message().text()).isEqualTo("Привет");
    assertThat(updates.get(1).callbackQuery().id()).isEqualTo("callback-1");
    assertThat(updates.get(1).callbackQuery().message().date()).isZero();
    assertThat(updates.get(1).callbackQuery().data()).isEqualTo("token");
    assertThat(updates.get(2).message().sticker().get("file_id").asText()).isEqualTo("s");
    assertThat(updates.get(3).message().document().get("file_id").asText()).isEqualTo("d");
    assertThat(updates.get(4).callbackQuery().message()).isNull();
    assertThat(updates.get(4).callbackQuery().data()).isNull();
    assertThat(updates.get(5).updateId()).isEqualTo(6);
    assertThat(updates.get(5).message()).isNull();
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/getUpdates"))
                .withRequestBody(
                    equalToJson(
                        """
                        {"timeout":25,"allowed_updates":["message","callback_query"]}
                        """)));
  }

  @Test
  void getsEmptyBatchWithOffset() {
    wireMock
        .getWireMock()
        .register(post(PREFIX + "/getUpdates").willReturn(okJson("{\"ok\":true,\"result\":[]}")));

    assertThat(client.getUpdates(100L)).isEmpty();
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/getUpdates"))
                .withRequestBody(
                    equalToJson(
                        """
                        {"offset":100,"timeout":25,"allowed_updates":["message","callback_query"]}
                        """)));
  }

  @Test
  void sendsMessageWithKeyboard() {
    stubSentMessage();
    TelegramInlineKeyboardMarkup keyboard =
        new TelegramInlineKeyboardMarkup(
            List.of(
                List.of(new TelegramInlineKeyboardButton("Отправить", "short-token")),
                List.of(new TelegramInlineKeyboardButton("Отмена", "cancel"))));

    TelegramMessage sent = client.sendMessage("-100123", "Привет", keyboard);

    assertThat(sent.messageId()).isEqualTo(7);
    assertThat(sent.chat().id()).isEqualTo(-100123L);
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/sendMessage"))
                .withRequestBody(
                    equalToJson(
                        """
                        {"chat_id":"-100123","text":"Привет","reply_markup":{"inline_keyboard":[
                          [{"text":"Отправить","callback_data":"short-token"}],
                          [{"text":"Отмена","callback_data":"cancel"}]]}}
                        """)));
  }

  @Test
  void sendsMessageWithoutKeyboard() {
    stubSentMessage();

    client.sendMessage("-100123", "Привет", null);

    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/sendMessage"))
                .withRequestBody(equalToJson("{\"chat_id\":\"-100123\",\"text\":\"Привет\"}")));
  }

  @Test
  void answersCallbackQuery() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/answerCallbackQuery")
                .willReturn(okJson("{\"ok\":true,\"result\":true}")));

    client.answerCallbackQuery("callback-1");

    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/answerCallbackQuery"))
                .withRequestBody(equalToJson("{\"callback_query_id\":\"callback-1\"}")));
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 403, 429, 500, 503})
  void preservesApiErrorsWithoutRetrying(int status) {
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
                            {"ok":false,"error_code":%d,"description":"failure %s",
                            "parameters":{"retry_after":12}}
                            """
                                .formatted(status, TOKEN))));

    TelegramApiException failure =
        catchThrowableOfType(
            () -> client.sendMessage("1", "text", null), TelegramApiException.class);

    assertThat(failure.getKind()).isEqualTo(TelegramApiException.Kind.API);
    assertThat(failure.getHttpStatus()).isEqualTo(status);
    assertThat(failure.getErrorCode()).isEqualTo(status);
    assertThat(failure.getRetryAfter()).isEqualTo(12);
    assertThat(failure).hasMessage("failure ***").hasNoCause();
    assertThat(failure).satisfies(error -> assertThat(error.getMessage()).doesNotContain(TOKEN));
    wireMock.getWireMock().verifyThat(1, postRequestedFor(urlEqualTo(PREFIX + "/sendMessage")));
  }

  @Test
  void rejectsApiFailureWithSuccessfulHttpStatus() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/answerCallbackQuery")
                .willReturn(
                    okJson(
                        """
                        {"ok":false,"error_code":400,"description":"query is too old"}
                        """)));

    TelegramApiException failure =
        catchThrowableOfType(() -> client.answerCallbackQuery("old"), TelegramApiException.class);

    assertThat(failure.getHttpStatus()).isEqualTo(200);
    assertThat(failure.getErrorCode()).isEqualTo(400);
    assertThat(failure.getRetryAfter()).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"", "not-json", "null", "{}", "{\"ok\":true}", "{\"ok\":true,\"result\":false}"})
  void rejectsInvalidCallbackResponses(String body) {
    wireMock.getWireMock().register(post(PREFIX + "/answerCallbackQuery").willReturn(okJson(body)));

    TelegramApiException failure =
        catchThrowableOfType(() -> client.answerCallbackQuery("id"), TelegramApiException.class);

    assertThat(failure.getKind()).isEqualTo(TelegramApiException.Kind.INVALID_RESPONSE);
    assertThat(failure)
        .hasNoCause()
        .satisfies(error -> assertThat(error.getMessage()).doesNotContain(TOKEN));
  }

  @Test
  void preservesHttpStatusForNonJsonServerError() {
    wireMock
        .getWireMock()
        .register(
            get(PREFIX + "/getMe").willReturn(aResponse().withStatus(502).withBody("Bad gateway")));

    TelegramApiException failure = catchThrowableOfType(client::getMe, TelegramApiException.class);

    assertThat(failure.getHttpStatus()).isEqualTo(502);
    assertThat(failure.getKind()).isEqualTo(TelegramApiException.Kind.INVALID_RESPONSE);
  }

  @Test
  void sanitizesTransportTimeout() {
    wireMock
        .getWireMock()
        .register(
            get(PREFIX + "/getMe")
                .willReturn(okJson("{\"ok\":true,\"result\":{}}").withFixedDelay(1000)));
    client = createClient(Duration.ofMillis(100));

    TelegramApiException failure = catchThrowableOfType(client::getMe, TelegramApiException.class);

    assertThat(failure.getKind()).isEqualTo(TelegramApiException.Kind.TRANSPORT);
    assertThat(failure)
        .hasNoCause()
        .satisfies(error -> assertThat(error.getMessage()).doesNotContain(TOKEN));
    wireMock.getWireMock().verifyThat(1, getRequestedFor(urlEqualTo(PREFIX + "/getMe")));
  }

  @Test
  void usesLongerReadTimeoutForPolling() {
    wireMock
        .getWireMock()
        .register(
            get(PREFIX + "/getMe")
                .willReturn(okJson("{\"ok\":true,\"result\":{}}").withFixedDelay(500)));
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/getUpdates")
                .willReturn(okJson("{\"ok\":true,\"result\":[]}").withFixedDelay(500)));
    client =
        new TelegramClient(
            wireMock.getHttpBaseUrl(),
            TOKEN,
            new ObjectMapper(),
            Duration.ofSeconds(1),
            Duration.ofMillis(100),
            Duration.ofSeconds(2));

    TelegramApiException failure = catchThrowableOfType(client::getMe, TelegramApiException.class);

    assertThat(failure.getKind()).isEqualTo(TelegramApiException.Kind.TRANSPORT);
    assertThat(client.getUpdates(null)).isEmpty();
  }

  private TelegramClient createClient(Duration readTimeout) {
    return new TelegramClient(
        wireMock.getHttpBaseUrl(),
        TOKEN,
        new ObjectMapper(),
        Duration.ofSeconds(1),
        readTimeout,
        Duration.ofSeconds(35));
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
}
