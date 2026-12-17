package ru.yandex.masterbot.adapter.telegram.inbound;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import ru.yandex.masterbot.adapter.telegram.TelegramUpdateSource;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.port.ButtonPayloadStore.StoredButtonPayload;
import ru.yandex.masterbot.port.UpdateSource.Batch;

@WireMockTest
class TelegramUpdateSourceTest {
  private static final String TOKEN = "123e4567-e89b-42d3-a456-426614174000";
  private static final String PREFIX = "/bottest";
  private static final Target TARGET = new Target(Channel.TELEGRAM, "4500000000");
  private static final ChannelUserRef FROM =
      new ChannelUserRef(Channel.TELEGRAM, "4500000001", "4500000000", "Анна Иванова");
  private static final String CHAT = "{\"id\":4500000000,\"type\":\"private\"}";
  private static final String USER =
      "{\"id\":4500000001,\"is_bot\":false,\"first_name\":\"Анна\",\"last_name\":\"Иванова\"}";
  private WireMockRuntimeInfo wireMock;
  private ButtonPayloadStore store;
  private TelegramUpdateSource source;

  @BeforeEach
  void setUp(WireMockRuntimeInfo runtimeInfo) {
    wireMock = runtimeInfo;
    store = mock(ButtonPayloadStore.class);
    TelegramClient client =
        new TelegramClient(
            runtimeInfo.getHttpBaseUrl(),
            "test",
            new ObjectMapper(),
            Duration.ofSeconds(2),
            Duration.ofSeconds(2),
            Duration.ofSeconds(2));
    source = new TelegramUpdateSource(client, new TelegramUpdateProcessor(client, store));
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/deleteWebhook").willReturn(okJson("{\"ok\":true,\"result\":true}")));
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/answerCallbackQuery")
                .willReturn(okJson("{\"ok\":true,\"result\":true}")));
  }

  @Test
  void convertsMixedBatchAndCountsIgnoredUpdatesForCursor() {
    when(store.find(TARGET, TOKEN))
        .thenAnswer(invocation -> {
          wireMock
              .getWireMock()
              .verifyThat(1, postRequestedFor(urlEqualTo(PREFIX + "/answerCallbackQuery")));
          return Optional.of(new StoredButtonPayload("confirm", "{\"version\":2}"));
        });
    stubUpdates(
        message(4, "\"text\":\"Привет\""),
        message(2, "\"text\":\"/start@our_bot one  два\""),
        callback(7, data(TOKEN), CHAT),
        message(8, "\"document\":{}"),
        "{\"update_id\":99,\"edited_message\":{}}");

    Batch batch = source.fetch("");

    assertThat(source.channel()).isEqualTo(Channel.TELEGRAM);
    assertThat(batch.nextCursor()).isEqualTo("100");
    assertThat(batch.events())
        .containsExactly(
            new IncomingEvent.Text(Channel.TELEGRAM, "4", FROM, "Привет"),
            new IncomingEvent.Command(Channel.TELEGRAM, "2", FROM, "start", List.of("one", "два")),
            new IncomingEvent.ButtonPress(
                Channel.TELEGRAM, "7", FROM, "confirm", "{\"version\":2}"),
            new IncomingEvent.Unsupported(Channel.TELEGRAM, "8", FROM, "document"));
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/getUpdates"))
                .withRequestBody(
                    equalToJson(
                        "{\"timeout\":25,\"allowed_updates\":[\"message\",\"callback_query\"]}")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "123"})
  void preservesCursorForEmptyBatch(String cursor) {
    stubUpdates();
    assertThat(source.fetch(cursor)).isEqualTo(new Batch(List.of(), cursor));
    String offset = cursor.isEmpty() ? "" : "\"offset\":" + cursor + ",";
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/getUpdates"))
                .withRequestBody(
                    equalToJson(
                        "{"
                            + offset
                            + "\"timeout\":25,"
                            + "\"allowed_updates\":[\"message\",\"callback_query\"]}")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"-1", "abc", " 1", "9223372036854775808"})
  void rejectsInvalidCursorBeforeRequest(String cursor) {
    assertThatIllegalArgumentException().isThrownBy(() -> source.fetch(cursor));
    wireMock.getWireMock().verifyThat(0, postRequestedFor(urlEqualTo(PREFIX + "/getUpdates")));
  }

  @ParameterizedTest
  @CsvSource({"document,document", "sticker,sticker", "photo,photo", "voice,message"})
  void convertsAttachments(String field, String kind) {
    stubUpdates(message(1, "\"" + field + "\":{}"));
    assertThat(source.fetch("").events())
        .containsExactly(new IncomingEvent.Unsupported(Channel.TELEGRAM, "1", FROM, kind));
  }

  @ParameterizedTest
  @CsvSource(
      value = {
        "\"document\":null,\"sticker\":{}|sticker",
        "\"document\":null,\"sticker\":null,\"photo\":{}|photo",
        "\"document\":null,\"sticker\":null,\"photo\":null|message"
      },
      delimiter = '|')
  void ignoresExplicitJsonNullWhenResolvingAttachment(String content, String kind) {
    stubUpdates(message(1, content));
    assertThat(source.fetch("").events())
        .containsExactly(new IncomingEvent.Unsupported(Channel.TELEGRAM, "1", FROM, kind));
  }

  @ParameterizedTest
  @ValueSource(strings = {"  /start", " Привет ", "   "})
  void preservesOriginalText(String text) {
    stubUpdates(message(1, "\"text\":" + new ObjectMapper().valueToTree(text)));
    assertThat(source.fetch("").events())
        .containsExactly(new IncomingEvent.Text(Channel.TELEGRAM, "1", FROM, text));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/start@our_bot one  два  ", "/start\tone\tдва"})
  void parsesCommandArgumentsWithoutChangingTheirContents(String text) {
    stubUpdates(message(1, "\"text\":" + new ObjectMapper().valueToTree(text)));
    assertThat(source.fetch("").events())
        .containsExactly(
            new IncomingEvent.Command(Channel.TELEGRAM, "1", FROM, "start", List.of("one", "два")));
  }

  @ParameterizedTest
  @CsvSource(
      value = {
        "\"first_name\":\"Анна\"|Анна",
        "\"last_name\":\"Иванова\"|Иванова",
        "\"username\":\"anna\"|anna",
        "\"first_name\":\"Анна\",\"last_name\":\"Иванова\"|Анна Иванова"
      },
      delimiter = '|')
  void resolvesDisplayNameFromAvailableUserFields(String fields, String expected) {
    String user = "{\"id\":4500000001,\"is_bot\":false," + fields + "}";
    stubUpdates(message(1, "\"text\":\"Привет\"").replace(USER, user));
    assertThat(source.fetch("").events())
        .extracting(event -> event.from().displayName())
        .containsExactly(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"group", "supergroup", "channel"})
  void advancesPastIgnoredChats(String type) {
    stubUpdates(message(20, "\"text\":\"hello\"").replace("private", type));
    assertThat(source.fetch("10")).isEqualTo(new Batch(List.of(), "21"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/@our_bot", "/ start", "/\tstart", "/   "})
  void handlesEmptyCommand(String text) {
    stubUpdates(message(1, "\"text\":" + new ObjectMapper().valueToTree(text)));
    assertThat(source.fetch("").events())
        .containsExactly(new IncomingEvent.Unsupported(Channel.TELEGRAM, "1", FROM, "command"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"\"data\":\"missing\"", "\"data\":\"\"", "\"game_short_name\":\"game\""})
  void acknowledgesAndSkipsInvalidOrMissingToken(String data) {
    stubUpdates(callback(1, data, CHAT));
    assertThat(source.fetch("")).isEqualTo(new Batch(List.of(), "2"));
    verifyAcknowledgement();
    verifyNoInteractions(store);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "not-a-uuid",
        "1-1-1-1-1",
        "123E4567-E89B-42D3-A456-426614174000",
        "123e4567-e89b-42d3-a456-426614174000 ",
        "secret\0value",
        "123e4567e89b42d3a456426614174000"
      })
  void acknowledgesMalformedTokenWithoutAccessingStore(String token) {
    stubUpdates(callback(1, data(token), CHAT));
    assertThat(source.fetch("")).isEqualTo(new Batch(List.of(), "2"));
    verifyAcknowledgement();
    verifyNoInteractions(store);
  }

  @Test
  void looksUpUnknownCanonicalTokenAfterAcknowledgement() {
    stubUpdates(callback(1, data(TOKEN), CHAT));
    assertThat(source.fetch("")).isEqualTo(new Batch(List.of(), "2"));
    verify(store).find(TARGET, TOKEN);
    verifyAcknowledgement();
  }

  @Test
  void rejectsTokenLongerThan64Utf8Bytes() {
    stubUpdates(callback(1, "\"data\":\"" + "я".repeat(33) + "\"", CHAT));
    assertThat(source.fetch("").events()).isEmpty();
    verifyNoInteractions(store);
    verifyAcknowledgement();
  }

  @ParameterizedTest
  @ValueSource(strings = {"group", "supergroup", "channel"})
  void acknowledgesAndSkipsCallbackOutsidePrivateChat(String type) {
    stubUpdates(callback(1, data(TOKEN), CHAT.replace("private", type)));
    assertThat(source.fetch("").events()).isEmpty();
    verifyNoInteractions(store);
    verifyAcknowledgement();
  }

  @Test
  void acknowledgesInlineCallbackWithoutInventingChat() {
    stubUpdates(
        "{\"update_id\":1,\"callback_query\":{\"id\":\"cb\",\"from\":"
            + USER
            + ",\"inline_message_id\":\"inline\",\"data\":\"token\"}}");
    assertThat(source.fetch("").events()).isEmpty();
    verifyNoInteractions(store);
    verifyAcknowledgement();
  }

  @Test
  void skipsUpdateWithoutSender() {
    stubUpdates(
        "{\"update_id\":1,\"message\":{\"message_id\":1,\"chat\":" + CHAT + ",\"text\":\"hi\"}}");
    assertThat(source.fetch("")).isEqualTo(new Batch(List.of(), "2"));
  }

  @Test
  void keepsActionWhenAcknowledgementFailsAndAllowsRepeatedDelivery() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/answerCallbackQuery")
                .willReturn(
                    aResponse()
                        .withStatus(400)
                        .withBody(
                            "{\"ok\":false,\"error_code\":400,\"description\":\"query is too"
                                + " old\"}")));
    when(store.find(TARGET, TOKEN)).thenReturn(Optional.of(new StoredButtonPayload("ok", "value")));
    stubUpdates(callback(1, data(TOKEN), CHAT));
    Batch first = source.fetch("");
    assertThat(first.events())
        .containsExactly(new IncomingEvent.ButtonPress(Channel.TELEGRAM, "1", FROM, "ok", "value"));
    assertThat(source.fetch("")).isEqualTo(first);
    verify(store, times(2)).find(TARGET, TOKEN);
  }

  @Test
  void propagatesDatabaseFailureAfterAcknowledgement() {
    when(store.find(TARGET, TOKEN)).thenThrow(new IllegalStateException("database unavailable"));
    stubUpdates(callback(1, data(TOKEN), CHAT));
    assertThatIllegalStateException().isThrownBy(() -> source.fetch(""));
    verifyAcknowledgement();
  }

  @Test
  void propagatesPollingFailure() {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/getUpdates")
                .willReturn(
                    aResponse()
                        .withStatus(500)
                        .withBody("{\"ok\":false,\"error_code\":500,\"description\":\"failed\"}")));
    assertThatThrownBy(() -> source.fetch("")).isInstanceOf(TelegramApiException.class);
    verifyNoInteractions(store);
  }

  private void stubUpdates(String... updates) {
    wireMock
        .getWireMock()
        .register(
            post(PREFIX + "/getUpdates")
                .willReturn(
                    okJson("{\"ok\":true,\"result\":[" + String.join(",", updates) + "]}")));
  }

  private void verifyAcknowledgement() {
    wireMock
        .getWireMock()
        .verifyThat(
            postRequestedFor(urlEqualTo(PREFIX + "/answerCallbackQuery"))
                .withRequestBody(equalToJson("{\"callback_query_id\":\"cb\"}")));
  }

  private static String message(long id, String content) {
    return "{\"update_id\":"
        + id
        + ",\"message\":{\"message_id\":1,\"date\":1,\"from\":"
        + USER
        + ",\"chat\":"
        + CHAT
        + ","
        + content
        + "}}";
  }

  private static String data(String token) {
    return "\"data\":" + new ObjectMapper().valueToTree(token);
  }

  private static String callback(long id, String data, String chat) {
    return "{\"update_id\":"
        + id
        + ",\"callback_query\":{\"id\":\"cb\",\"from\":"
        + USER
        + ",\"message\":{\"message_id\":1,\"date\":0,\"chat\":"
        + chat
        + "},"
        + data
        + "}}";
  }
}
