package ru.yandex.masterbot.adapter.yandex360.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.adapter.yandex360.dto.UpdatesResponse;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexBotRequest;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexChat;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexServerAction;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexUpdate;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexUser;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

@Component
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexUpdateSource implements UpdateSource {

  private static final int BATCH_SIZE = 25;

  private static final String PRIVATE_CHAT = "private";

  private final YandexClient client;

  public YandexUpdateSource(YandexClient client) {
    this.client = client;
  }

  @Override
  public Channel channel() {
    return Channel.YANDEX360;
  }

  /**
   * Получает пачку обновлений и преобразует поддерживаемые события в независимый от мессенджера
   * формат.
   *
   * <p>Курсор не сохраняется здесь: его фиксирует общий polling lifecycle после успешной обработки
   * всей пачки.
   */
  @Override
  public Batch fetch(String cursor) {
    Objects.requireNonNull(cursor, "курсор не должен быть null");

    long offset = parseOffset(cursor);

    UpdatesResponse response = client.getUpdates(offset, BATCH_SIZE);

    if (response == null) {
      throw new IllegalStateException("Яндекс API вернул пустой ответ");
    }

    List<YandexUpdate> updates = response.updates() == null ? List.of() : response.updates();

    for (YandexUpdate update : updates) {
      Objects.requireNonNull(update, "обновление Яндекс 360 не должно быть null");
      Objects.requireNonNull(update.updateId(), "update_id не должен быть null");
    }

    // Неподдерживаемые чаты и отправители не создают событий,
    // но их update_id всё равно учитываются при расчёте курсора.
    List<IncomingEvent> events =
        updates.stream().map(this::mapEvent).flatMap(Optional::stream).toList();

    String nextCursor = cursor;

    if (!updates.isEmpty()) {
      long maxUpdateId = updates.stream().mapToLong(YandexUpdate::updateId).max().orElseThrow();

      nextCursor = Long.toString(Math.addExact(maxUpdateId, 1));
    }

    return new Batch(events, nextCursor);
  }

  private long parseOffset(String cursor) {
    if (cursor.isEmpty()) {
      return 0L;
    }

    if (!cursor.matches("[0-9]+")) {
      throw new IllegalArgumentException("Некорректный курсор Яндекс 360: " + cursor);
    }

    return Long.parseLong(cursor);
  }

  /**
   * Группы, каналы и сообщения от роботов игнорируются. Для личных чатов поддерживаются текст,
   * команды и server_action.
   */
  private Optional<IncomingEvent> mapEvent(YandexUpdate update) {
    YandexChat chat = update.chat();
    YandexUser user = update.from();

    if (chat == null || !PRIVATE_CHAT.equals(chat.type())) {
      return Optional.empty();
    }

    if (user != null && Boolean.TRUE.equals(user.robot())) {
      return Optional.empty();
    }

    String updateId = Long.toString(update.updateId());
    ChannelUserRef from = refOf(update);

    Optional<IncomingEvent> buttonEvent = mapButtonPress(update.botRequest(), updateId, from);

    if (buttonEvent.isPresent()) {
      return buttonEvent;
    }

    String text = update.text();

    if (text == null || text.isBlank()) {
      return Optional.of(
          new IncomingEvent.Unsupported(
              Channel.YANDEX360, updateId, from, "non_text_or_unsupported_update"));
    }

    String trimmed = text.strip();

    if (trimmed.startsWith("/")) {
      String commandToken = trimmed.split("\\s+", 2)[0].substring(1);

      if (!commandToken.isBlank()) {
        return Optional.of(toCommand(updateId, from, trimmed));
      }
    }

    return Optional.of(new IncomingEvent.Text(Channel.YANDEX360, updateId, from, trimmed));
  }

  private Optional<IncomingEvent> mapButtonPress(
      YandexBotRequest botRequest, String updateId, ChannelUserRef from) {

    if (botRequest == null) {
      return Optional.empty();
    }

    YandexServerAction action = botRequest.serverAction();

    if (action == null) {
      return Optional.empty();
    }

    if (action.name() == null || action.name().isBlank()) {
      return Optional.of(
          new IncomingEvent.Unsupported(
              Channel.YANDEX360, updateId, from, "invalid_server_action"));
    }

    JsonNode payload = action.payload();

    String payloadString =
        payload == null || payload.isNull()
            ? "null"
            : payload.isTextual() ? payload.asText() : payload.toString();

    return Optional.of(
        new IncomingEvent.ButtonPress(
            Channel.YANDEX360, updateId, from, action.name(), payloadString));
  }

  private IncomingEvent.Command toCommand(String updateId, ChannelUserRef from, String text) {

    String[] parts = text.split("\\s+");
    String commandName = parts[0].substring(1);

    List<String> args =
        parts.length > 1 ? Arrays.asList(parts).subList(1, parts.length) : List.of();

    return new IncomingEvent.Command(Channel.YANDEX360, updateId, from, commandName, args);
  }

  private ChannelUserRef refOf(YandexUpdate update) {
    YandexUser user = update.from();
    YandexChat chat = update.chat();

    String externalId = user == null || user.id() == null ? "unknown" : user.id();

    String chatId = chat == null || chat.id() == null ? "unknown" : chat.id();

    return new ChannelUserRef(Channel.YANDEX360, externalId, chatId, displayNameOf(user));
  }

  private String displayNameOf(YandexUser user) {
    if (user == null) {
      return "Unknown";
    }

    if (user.displayName() != null && !user.displayName().isBlank()) {
      return user.displayName();
    }

    if (user.login() != null && !user.login().isBlank()) {
      return user.login();
    }

    if (user.id() != null && !user.id().isBlank()) {
      return user.id();
    }

    return "Unknown";
  }
}
