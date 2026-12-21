package ru.yandex.masterbot.adapter.telegram.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramBotFullInfo;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardMarkup;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramMessage;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramResponse;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;

/** Тонкий HTTP-клиент Bot API. Не сохраняет offset и не повторяет запросы. */
public class TelegramClient {
  private static final List<String> ALLOWED_UPDATES = List.of("message", "callback_query");
  private final RestClient client;
  private final RestClient pollingClient;
  private final ObjectMapper mapper;
  private final String token;

  public TelegramClient(
      String baseUrl,
      String token,
      ObjectMapper mapper,
      Duration connectTimeout,
      Duration readTimeout,
      Duration pollingReadTimeout) {
    if (token == null || token.isBlank()) {
      throw new IllegalArgumentException("Telegram token is required");
    }
    TelegramHttpLogFilter.install();
    this.token = token;
    this.mapper = mapper;
    HttpClient httpClient =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .version(HttpClient.Version.HTTP_1_1)
            .build();
    this.client = createClient(baseUrl, httpClient, readTimeout);
    this.pollingClient = createClient(baseUrl, httpClient, pollingReadTimeout);
  }

  /** Возвращает сведения BotFullInfo о боте без параметров запроса. */
  public TelegramBotFullInfo getMe() {
    return execute(client.get().uri("/getMe"), mapper.constructType(TelegramBotFullInfo.class));
  }

  /** Получает пачку; null означает отсутствие offset при первом опросе. */
  public List<TelegramUpdate> getUpdates(Long offset) {
    return execute(
        pollingClient
            .post()
            .uri("/getUpdates")
            .contentType(MediaType.APPLICATION_JSON)
            .body(new UpdatesRequest(offset, 25, ALLOWED_UPDATES)),
        mapper.getTypeFactory().constructCollectionType(List.class, TelegramUpdate.class));
  }

  /** Регистрирует webhook без удаления накопленных обновлений. */
  public void setWebhook(String url, String secretToken) {
    try {
      Boolean result =
          execute(
              client
                  .post()
                  .uri("/setWebhook")
                  .contentType(MediaType.APPLICATION_JSON)
                  .body(new WebhookRequest(url, secretToken, 1, ALLOWED_UPDATES, false)),
              mapper.constructType(Boolean.class));
      if (!result) {
        throw invalidResponse(200);
      }
    } catch (TelegramApiException exception) {
      // Telegram может отразить секрет из запроса в описании ошибки.
      throw new TelegramApiException(
          exception.getKind(),
          exception.getHttpStatus(),
          exception.getErrorCode(),
          "Telegram webhook setup failed",
          exception.getRetryAfter());
    }
  }

  /** Удаляет webhook перед polling, сохраняя накопленные обновления. */
  public void deleteWebhook() {
    Boolean result =
        execute(
            client
                .post()
                .uri("/deleteWebhook")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DeleteWebhookRequest(false)),
            mapper.constructType(Boolean.class));
    if (!result) {
      throw invalidResponse(200);
    }
  }

  /** Отправляет текст и необязательную inline-клавиатуру в указанный чат. */
  public TelegramMessage sendMessage(
      String chatId, String text, TelegramInlineKeyboardMarkup replyMarkup) {
    return execute(
        client
            .post()
            .uri("/sendMessage")
            .contentType(MediaType.APPLICATION_JSON)
            .body(new SendRequest(chatId, text, replyMarkup)),
        mapper.constructType(TelegramMessage.class));
  }

  /**
   * Подтверждает нажатие без уведомления; политика обработки отказа остаётся у вызывающего кода.
   */
  public void answerCallbackQuery(String callbackQueryId) {
    Boolean answered =
        execute(
            client
                .post()
                .uri("/answerCallbackQuery")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CallbackRequest(callbackQueryId)),
            mapper.constructType(Boolean.class));
    if (!answered) {
      throw invalidResponse(200);
    }
  }

  private @NonNull RestClient createClient(
      String baseUrl, HttpClient httpClient, Duration timeout) {
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(timeout);
    return RestClient.builder().baseUrl(baseUrl + "/bot" + token).requestFactory(factory).build();
  }

  private <T> T execute(RestClient.@NonNull RequestHeadersSpec<?> request, JavaType resultType) {
    try {
      return request.exchange((httpRequest, response) -> {
        int status = response.getStatusCode().value();
        TelegramResponse<T> envelope;
        try {
          envelope =
              mapper.readValue(
                  response.getBody(),
                  mapper
                      .getTypeFactory()
                      .constructParametricType(TelegramResponse.class, resultType));
        } catch (JsonProcessingException exception) {
          throw invalidResponse(status);
        } catch (IOException exception) {
          throw new TelegramApiException(
              TelegramApiException.Kind.TRANSPORT,
              status,
              null,
              "Telegram response could not be read",
              null);
        }
        if (envelope == null || envelope.ok() == null) {
          throw invalidResponse(status);
        }
        if (!response.getStatusCode().is2xxSuccessful() || !envelope.ok()) {
          String description = envelope.description();
          throw new TelegramApiException(
              TelegramApiException.Kind.API,
              status,
              envelope.errorCode(),
              description == null
                  ? "Telegram API request failed"
                  : description.replace(token, "***"),
              envelope.parameters() == null ? null : envelope.parameters().retryAfter());
        }
        if (envelope.result() == null) {
          throw invalidResponse(status);
        }
        return envelope.result();
      });
    } catch (ResourceAccessException exception) {
      // Исходное исключение может содержать URL с токеном, поэтому cause не переносится.
      throw new TelegramApiException(
          TelegramApiException.Kind.TRANSPORT,
          null,
          null,
          "Telegram transport request failed",
          null);
    }
  }

  @NonNull
  private TelegramApiException invalidResponse(int status) {
    return new TelegramApiException(
        TelegramApiException.Kind.INVALID_RESPONSE,
        status,
        null,
        "Invalid Telegram response",
        null);
  }

  private record WebhookRequest(
      String url,
      @JsonProperty("secret_token") String secretToken,
      @JsonProperty("max_connections") int maxConnections,
      @JsonProperty("allowed_updates") List<String> allowedUpdates,
      @JsonProperty("drop_pending_updates") boolean dropPendingUpdates) {
    @Override
    public @NonNull String toString() {
      return "WebhookRequest[url=***, secretToken=***]";
    }
  }

  private record DeleteWebhookRequest(
      @JsonProperty("drop_pending_updates") boolean dropPendingUpdates) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record UpdatesRequest(
      Long offset, int timeout, @JsonProperty("allowed_updates") List<String> allowedUpdates) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record SendRequest(
      @JsonProperty("chat_id") String chatId,
      String text,
      @JsonProperty("reply_markup") TelegramInlineKeyboardMarkup replyMarkup) {
    @Override
    public @NonNull String toString() {
      return "SendRequest[chatId=***, text=***, replyMarkup=***]";
    }
  }

  private record CallbackRequest(@JsonProperty("callback_query_id") String callbackQueryId) {
    @Override
    public @NonNull String toString() {
      return "CallbackRequest[callbackQueryId=***]";
    }
  }
}
