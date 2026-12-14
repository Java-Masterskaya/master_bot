package ru.yandex.masterbot.adapter.yandex360.outbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.net.http.HttpClient;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;

class YandexMessengerSenderTest {

  private static final String TOKEN = "test-token";

  private WireMockServer wireMockServer;

  private YandexMessengerSender sender;

  @BeforeEach
  void setUp() {
    wireMockServer = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    wireMockServer.start();

    HttpClient httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    RestClient restClient =
        RestClient.builder()
            .requestFactory(new JdkClientHttpRequestFactory(httpClient))
            .baseUrl(wireMockServer.baseUrl() + "/bot/v1")
            .defaultHeader(HttpHeaders.AUTHORIZATION, "OAuth " + TOKEN)
            .build();

    sender = new YandexMessengerSender(new YandexClient(restClient, new ObjectMapper()));
  }

  @AfterEach
  void tearDown() {
    wireMockServer.stop();
  }

  @Test
  void sendsTextButtonsAndIdempotencyKey() {
    wireMockServer.stubFor(
        post(urlPathEqualTo("/bot/v1/messages/sendText/"))
            .withHeader("Authorization", equalTo("OAuth " + TOKEN))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "chat_id": "chat-123",
                      "text": "Выберите действие",
                      "payload_id": "message-key-42",
                      "suggest_buttons": {
                        "layout": "true",
                        "buttons": [
                          [
                            {
                              "title": "Продолжить",
                              "directives": [
                                {
                                  "type": "server_action",
                                  "name": "continue",
                                  "payload": "v3"
                                }
                              ]
                            },
                            {
                              "title": "Начать заново",
                              "directives": [
                                {
                                  "type": "server_action",
                                  "name": "restart",
                                  "payload": "v3"
                                }
                              ]
                            }
                          ],
                          [
                            {
                              "title": "Отмена",
                              "directives": [
                                {
                                  "type": "server_action",
                                  "name": "cancel",
                                  "payload": "v3"
                                }
                              ]
                            }
                          ]
                        ]
                      }
                    }
                    """))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"ok": true, "message_id": 123}
                        """)));

    OutgoingMessage message =
        new OutgoingMessage(
            new Target(Channel.YANDEX360, "chat-123"),
            "Выберите действие",
            List.of(
                List.of(
                    new Button("continue", "Продолжить", "v3"),
                    new Button("restart", "Начать заново", "v3")),
                List.of(new Button("cancel", "Отмена", "v3"))),
            "message-key-42");

    assertDoesNotThrow(() -> sender.send(message));

    wireMockServer.verify(
        1,
        com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
            urlPathEqualTo("/bot/v1/messages/sendText/")));
  }

  @Test
  void sendsTextWithoutOptionalFieldsWhenButtonsAndIdempotencyAreAbsent() {
    wireMockServer.stubFor(
        post(urlPathEqualTo("/bot/v1/messages/sendText/"))
            .withRequestBody(
                equalToJson(
                    """
                    {
                      "chat_id": "chat-123",
                      "text": "Обычное сообщение"
                    }
                    """))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        """
                        {"ok": true, "message_id": 124}
                        """)));

    OutgoingMessage message =
        new OutgoingMessage(
            new Target(Channel.YANDEX360, "chat-123"), "Обычное сообщение", List.of(), null);

    assertDoesNotThrow(() -> sender.send(message));

    wireMockServer.verify(
        1,
        com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
            urlPathEqualTo("/bot/v1/messages/sendText/")));
  }
}
