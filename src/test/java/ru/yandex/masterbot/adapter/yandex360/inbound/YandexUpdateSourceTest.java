package ru.yandex.masterbot.adapter.yandex360.inbound;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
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
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

class YandexUpdateSourceTest {

  private static final String TOKEN = "test-token";

  private WireMockServer wireMockServer;

  private YandexUpdateSource source;

  private final ObjectMapper objectMapper = new ObjectMapper();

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

    source = new YandexUpdateSource(new YandexClient(restClient, objectMapper));
  }

  @AfterEach
  void tearDown() {
    wireMockServer.stop();
  }

  @Test
  void shouldMapTextCommandAndButtonAndIgnoreUnsupportedSendersAndChats() {
    stubUpdates(
        """
        {
          "ok": true,
          "updates": [
            {
              "update_id": 101,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {
                "id": "user-1",
                "display_name": "Test User",
                "login": "test",
                "robot": false
              },
              "text": "Hello"
            },
            {
              "update_id": 102,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {"id": "user-1", "display_name": "Test User"},
              "text": "/start topic"
            },
            {
              "update_id": 103,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {"id": "user-1", "display_name": "Test User"},
              "bot_request": {
                "server_action": {
                  "name": "confirm",
                  "payload": {
                    "applicationId": 42,
                    "version": 3
                  }
                }
              }
            },
            {
              "update_id": 104,
              "chat": {"type": "group", "id": "group-1"},
              "from": {"id": "user-2", "robot": false},
              "text": "Group message"
            },
            {
              "update_id": 105,
              "chat": {"type": "channel", "id": "channel-1"},
              "from": {"id": "user-3", "robot": false},
              "text": "Channel message"
            },
            {
              "update_id": 106,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {"id": "robot-1", "robot": true},
              "text": "Robot message"
            }
          ]
        }
        """);

    UpdateSource.Batch batch = source.fetch("100");

    assertEquals(Channel.YANDEX360, source.channel());
    assertEquals("107", batch.nextCursor());
    assertEquals(3, batch.events().size());

    IncomingEvent.Text text = assertInstanceOf(IncomingEvent.Text.class, batch.events().get(0));

    assertEquals("101", text.updateId());
    assertEquals("Hello", text.text());
    assertEquals("user-1", text.from().userId());
    assertEquals("chat-1", text.from().chatId());
    assertEquals("Test User", text.from().displayName());

    IncomingEvent.Command command =
        assertInstanceOf(IncomingEvent.Command.class, batch.events().get(1));

    assertEquals("102", command.updateId());
    assertEquals("start", command.name());
    assertEquals(List.of("topic"), command.args());

    IncomingEvent.ButtonPress button =
        assertInstanceOf(IncomingEvent.ButtonPress.class, batch.events().get(2));

    assertEquals("103", button.updateId());
    assertEquals("confirm", button.actionId());

    JsonNode payload = readTree(button.payload());

    assertEquals(42, payload.get("applicationId").asInt());
    assertEquals(3, payload.get("version").asInt());

    wireMockServer.verify(
        getRequestedFor(urlPathEqualTo("/bot/v1/messages/getUpdates/"))
            .withQueryParam("offset", equalTo("100"))
            .withQueryParam("limit", equalTo("25")));
  }

  @Test
  void shouldAdvanceCursorWhenAllUpdatesAreIgnored() {
    stubUpdates(
        """
        {
          "ok": true,
          "updates": [
            {
              "update_id": 201,
              "chat": {"type": "group", "id": "group-1"},
              "from": {"id": "user-1"},
              "text": "Group message"
            },
            {
              "update_id": 205,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {"id": "robot-1", "robot": true},
              "text": "Robot message"
            }
          ]
        }
        """);

    UpdateSource.Batch batch = source.fetch("200");

    assertTrue(batch.events().isEmpty());
    assertEquals("206", batch.nextCursor());
  }

  @Test
  void shouldKeepCursorWhenThereAreNoUpdates() {
    stubUpdates(
        """
        {
          "ok": true,
          "updates": []
        }
        """);

    UpdateSource.Batch batch = source.fetch("300");

    assertTrue(batch.events().isEmpty());
    assertEquals("300", batch.nextCursor());
  }

  @Test
  void shouldUseMaximumUpdateIdRegardlessOfResponseOrder() {
    stubUpdates(
        """
        {
          "ok": true,
          "updates": [
            {
              "update_id": 402,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {"id": "user-1"},
              "text": "Second"
            },
            {
              "update_id": 401,
              "chat": {"type": "private", "id": "chat-1"},
              "from": {"id": "user-1"},
              "text": "First"
            }
          ]
        }
        """);

    UpdateSource.Batch batch = source.fetch("400");

    assertEquals("403", batch.nextCursor());
    assertEquals(2, batch.events().size());
  }

  @Test
  void shouldUseZeroOffsetForInitialCursor() {
    stubUpdates(
        """
        {
          "ok": true,
          "updates": []
        }
        """);

    UpdateSource.Batch batch = source.fetch("");

    assertEquals("", batch.nextCursor());

    wireMockServer.verify(
        getRequestedFor(urlPathEqualTo("/bot/v1/messages/getUpdates/"))
            .withQueryParam("offset", equalTo("0"))
            .withQueryParam("limit", equalTo("25")));
  }

  @Test
  void shouldRejectInvalidCursor() {
    assertThrows(IllegalArgumentException.class, () -> source.fetch("not-a-number"));
  }

  @Test
  void shouldRejectNegativeCursor() {
    assertThrows(IllegalArgumentException.class, () -> source.fetch("-1"));
  }

  private void stubUpdates(String responseBody) {
    wireMockServer.stubFor(
        get(urlPathEqualTo("/bot/v1/messages/getUpdates/")).willReturn(okJson(responseBody)));
  }

  private JsonNode readTree(String json) {
    try {
      return objectMapper.readTree(json);
    } catch (Exception exception) {
      throw new AssertionError("Не удалось разобрать payload кнопки", exception);
    }
  }
}
