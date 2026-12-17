package ru.yandex.masterbot.adapter.telegram.client;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.logging.Filter;
import java.util.logging.Level;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardButton;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramInlineKeyboardMarkup;

@WireMockTest
class TelegramClientLoggingTest {
  @Test
  void masksSecretsInActualJulAndSpringDebugOutput(WireMockRuntimeInfo wireMock) throws Exception {
    String token = "123:logging-secret";
    String text = "private-message-marker";
    String callbackData = "private-callback-marker";
    String callbackId = "private-query-marker";
    String webhookSecret = "private-webhook-secret";
    String webhookUrl = "https://example.org/private-webhook-marker";
    wireMock
        .getWireMock()
        .register(
            post("/bot" + token + "/sendMessage")
                .willReturn(
                    okJson(
                        """
                        {"ok":true,"result":{"message_id":1,"chat":{"id":1,"type":"private"}}}
                        """)));
    wireMock
        .getWireMock()
        .register(
            post("/bot" + token + "/answerCallbackQuery")
                .willReturn(okJson("{\"ok\":true,\"result\":true}")));
    wireMock
        .getWireMock()
        .register(
            post("/bot" + token + "/setWebhook")
                .willReturn(okJson("{\"ok\":true,\"result\":true}")));
    wireMock.getWireMock().register(get("/health").willReturn(ok()));

    ByteArrayOutputStream julOutput = new ByteArrayOutputStream();
    java.util.logging.Logger julLogger =
        java.util.logging.Logger.getLogger("jdk.httpclient.HttpClient");
    Filter previousJulFilter = julLogger.getFilter();
    Level previousJulLevel = julLogger.getLevel();
    boolean previousParentHandlers = julLogger.getUseParentHandlers();
    StreamHandler handler = new StreamHandler(julOutput, new SimpleFormatter());
    handler.setLevel(Level.ALL);
    Logger springLogger =
        (Logger) LoggerFactory.getLogger("org.springframework.web.client.DefaultRestClient");
    ch.qos.logback.classic.Level previousSpringLevel = springLogger.getLevel();
    boolean previousAdditive = springLogger.isAdditive();
    PatternLayoutEncoder encoder = new PatternLayoutEncoder();
    encoder.setContext(springLogger.getLoggerContext());
    encoder.setPattern("%msg%n");
    encoder.start();
    OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
    appender.setContext(springLogger.getLoggerContext());
    appender.setEncoder(encoder);
    ByteArrayOutputStream springOutput = new ByteArrayOutputStream();
    appender.setOutputStream(springOutput);
    appender.start();
    try {
      julLogger.setLevel(Level.ALL);
      julLogger.setUseParentHandlers(false);
      julLogger.addHandler(handler);
      springLogger.setLevel(ch.qos.logback.classic.Level.DEBUG);
      springLogger.setAdditive(false);
      springLogger.addAppender(appender);
      TelegramClient client =
          new TelegramClient(
              wireMock.getHttpBaseUrl(),
              token,
              new ObjectMapper(),
              Duration.ofSeconds(1),
              Duration.ofSeconds(2),
              Duration.ofSeconds(35));

      client.sendMessage(
          "1",
          text,
          new TelegramInlineKeyboardMarkup(
              List.of(List.of(new TelegramInlineKeyboardButton("Send", callbackData)))));
      client.answerCallbackQuery(callbackId);
      client.setWebhook(webhookUrl, webhookSecret);
      try (HttpClient unrelatedClient = HttpClient.newHttpClient()) {
        unrelatedClient.send(
            HttpRequest.newBuilder(URI.create(wireMock.getHttpBaseUrl() + "/health")).build(),
            HttpResponse.BodyHandlers.discarding());
      }
      handler.flush();

      String julLogs = julOutput.toString(StandardCharsets.UTF_8);
      String springLogs = springOutput.toString(StandardCharsets.UTF_8);
      assertThat(julLogs).contains("REQUEST:", "RESPONSE:", "/bot***/sendMessage", "/health");
      assertThat(springLogs).contains("Writing [SendRequest[", "Writing [CallbackRequest[");
      assertThat(springLogs).contains("Writing [WebhookRequest[");
      assertThat(julLogs + springLogs)
          .doesNotContain(token, text, callbackData, callbackId, webhookSecret, webhookUrl);
    } finally {
      julLogger.removeHandler(handler);
      handler.close();
      julLogger.setFilter(previousJulFilter);
      julLogger.setLevel(previousJulLevel);
      julLogger.setUseParentHandlers(previousParentHandlers);
      springLogger.detachAppender(appender);
      appender.stop();
      encoder.stop();
      springLogger.setLevel(previousSpringLevel);
      springLogger.setAdditive(previousAdditive);
    }
  }
}
