package ru.yandex.masterbot.adapter.yandex360;

import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.adapter.yandex360.dto.UpdatesResponse;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexUpdate;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexUser;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

/** Источник событий Яндекс Мессенджера: опрашивает API и превращает апдейты в IncomingEvent. */
@Component
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexUpdateSource implements UpdateSource {

  /** Размер пачки как у Telegram: достаточно для одного цикла, не перегружает API. */
  private static final int BATCH_SIZE = 25;

  private final YandexClient client;

  public YandexUpdateSource(YandexClient client) {
    this.client = client;
  }

  @Override
  public Channel channel() {
    return Channel.YANDEX360;
  }

  /**
   * Один цикл опроса: cursor — это offset из прошлого запроса (максимальный updateId + 1). В
   * отличие от Telegram, offset здесь обязательный, поэтому при пустом курсоре начинаем с 0.
   */
  @Override
  public Batch fetch(String cursor) {
    long offset = parseOffset(cursor);

    // Оболочку с ok=false клиент проверяет сам — сюда доходит только валидный ответ
    UpdatesResponse response = client.getUpdates(offset, BATCH_SIZE);
    List<YandexUpdate> updates = response.updates() == null ? List.of() : response.updates();

    List<IncomingEvent> events = updates.stream().map(this::mapEvent).toList();

    // Курсор продвигаем всегда: пустая пачка возвращает прежний cursor (или "" при первом опросе),
    // непустая — максимальный updateId + 1
    String nextCursor = cursor == null ? "" : cursor;
    if (!updates.isEmpty()) {
      long maxId =
          updates.stream()
              .filter(u -> u.updateId() != null)
              .mapToLong(YandexUpdate::updateId)
              .max()
              .orElse(-1L);
      if (maxId >= 0) {
        nextCursor = Long.toString(maxId + 1);
      }
    }

    return new Batch(events, nextCursor);
  }

  /** Парсит курсор; пустой или нечитаемый трактуется как «начало» — offset 0. */
  private long parseOffset(String cursor) {
    if (cursor == null || cursor.isBlank()) {
      return 0L;
    }
    try {
      return Long.parseLong(cursor.trim());
    } catch (NumberFormatException ignored) {
      return 0L; // курсор не парсится — читаем с начала, дубликаты отсечёт идемпотентность выше
    }
  }

  /**
   * Преобразует апдейт в событие канала. Апдейт без текста (вложение и прочее) фиксируется как
   * Unsupported — offset при этом двигается.
   */
  @NonNull
  private IncomingEvent mapEvent(@NonNull YandexUpdate update) {
    Channel channel = Channel.YANDEX360;
    String updateId = Long.toString(update.updateId());

    // chatId берём из сообщения, а не из автора: в группах у одного пользователя чатов много
    String chatId = update.chat() == null || update.chat().id() == null ? null : update.chat().id();
    ChannelUserRef from = refOf(channel, update.from(), chatId);

    String text = update.text();
    if (text == null || text.isBlank()) {
      return new IncomingEvent.Unsupported(channel, updateId, from, "message_without_text");
    }
    String trimmed = text.strip();
    if (trimmed.startsWith("/")) {
      return toCommand(channel, updateId, from, trimmed);
    }
    return new IncomingEvent.Text(channel, updateId, from, trimmed);
  }

  /** Разбирает "/команда arg1 arg2" на имя без слэша и список аргументов. */
  @NonNull
  private IncomingEvent toCommand(
      Channel channel, String updateId, ChannelUserRef from, @NonNull String text) {
    String[] parts = text.split("\\s+");
    String name = parts[0].substring(1);

    // Mention бота в группах: "/start@my_bot" — срезаем
    int mentionIndex = name.indexOf('@');
    if (mentionIndex >= 0) {
      name = name.substring(0, mentionIndex);
    }
    List<String> args = Arrays.stream(parts).skip(1).toList();
    return new IncomingEvent.Command(channel, updateId, from, name, args);
  }

  /** Ссылка на автора; id строковый, отображаемое имя — displayName, а не логин. */
  @NonNull
  private ChannelUserRef refOf(Channel channel, YandexUser user, String chatId) {
    if (user == null) {
      return new ChannelUserRef(channel, "unknown", chatId == null ? "unknown" : chatId, null);
    }
    return new ChannelUserRef(
        channel,
        user.id() == null ? "unknown" : user.id(),
        chatId == null ? "unknown" : chatId,
        user.displayName());
  }
}
