package ru.yandex.masterbot.adapter.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramCallbackQuery;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramMessage;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUser;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

/** Источник событий Telegram: опрашивает Bot API и превращает апдейты в IncomingEvent. */
@Component
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramUpdateSource implements UpdateSource {

  private final TelegramClient client;

  public TelegramUpdateSource(TelegramClient client) {
    this.client = client;
  }

  @Override
  public Channel channel() {
    return Channel.TELEGRAM;
  }

  /** Один цикл опроса: cursor — это offset из прошлого запроса (максимальный updateId + 1). */
  @Override
  public Batch fetch(String cursor) {
    Long offset = null;
    if (cursor != null && !cursor.isBlank()) {
      try {
        offset = Long.parseLong(cursor.trim());
      } catch (NumberFormatException ignored) {
        // курсор не парсится — начинаем с начала, offset остаётся null
      }
    }

    // Долгий опрос: пачка апдейтов может прийти не сразу, поэтому у pollingClient свой таймаут
    List<TelegramUpdate> updates = client.getUpdates(offset);

    // Мапим каждый апдейт; никаких null — нераспознанное уходит в Unsupported
    List<IncomingEvent> events = updates.stream().map(this::mapEvent).toList();

    // Курсор продвигаем всегда: пустая пачка возвращает прежний cursor (или "" при первом опросе),
    // непустая — максимальный updateId + 1. Это подтверждает обработку апдейтов для Telegram.
    String nextCursor =
        updates.isEmpty()
            ? (cursor == null ? "" : cursor)
            : Long.toString(
                updates.stream().mapToLong(TelegramUpdate::updateId).max().orElseThrow() + 1);

    return new Batch(events, nextCursor);
  }

  /** Преобразует апдейт в событие канала; поддерживаются message и callback_query. */
  private @NonNull IncomingEvent mapEvent(@NonNull TelegramUpdate update) {
    Channel channel = Channel.TELEGRAM;
    String updateId = Long.toString(update.updateId());

    // Обычное сообщение (не отредактированное и не из канала)
    TelegramMessage message = update.message();
    if (message != null) {
      // chatId берём из сообщения: у автора он свой для каждого апдейта, не для пользователя
      ChannelUserRef from = refOf(channel, message.from(), String.valueOf(message.chat().id()));

      String text = message.text();
      // Фото, документы, стикеры и прочее без текста не теряем — фиксируем как Unsupported
      if (text == null || text.isBlank()) {
        return new IncomingEvent.Unsupported(channel, updateId, from, kindOf(message));
      }
      String trimmed = text.strip();
      if (trimmed.startsWith("/")) {
        return toCommand(channel, updateId, from, trimmed);
      }
      return new IncomingEvent.Text(channel, updateId, from, trimmed);
    }

    // Нажатие inline-кнопки
    TelegramCallbackQuery callback = update.callbackQuery();
    if (callback != null) {
      // message отсутствует у inline-кнопок; chat у недоступных сообщений
      TelegramMessage origin = callback.message();
      String chatId =
          origin == null || origin.chat() == null ? null : String.valueOf(origin.chat().id());
      ChannelUserRef from = refOf(channel, callback.from(), chatId);

      String data = callback.data();
      // null бывает у game-кнопок: фиксируем и двигаем offset, не роняя поток
      if (data == null) {
        return new IncomingEvent.Unsupported(channel, updateId, from, "callback_without_data");
      }
      return new IncomingEvent.ButtonPress(channel, updateId, from, actionIdOf(data), data);
    }

    // Страховка на будущее расширение allowed_updates
    return new IncomingEvent.Unsupported(channel, updateId, unknownRef(channel), "unknown");
  }

  /** Разбирает "/команда arg1 arg2" на имя без слэша и список аргументов. */
  @NonNull
  private IncomingEvent toCommand(
      Channel channel, String updateId, ChannelUserRef from, @NonNull String text) {
    String[] parts = text.split("\\s+");
    String name = parts[0].substring(1);
    // Telegram добавляет к команде mention бота в группах: "/start@my_bot" — срезаем
    int mentionIndex = name.indexOf('@');
    if (mentionIndex >= 0) {
      name = name.substring(0, mentionIndex);
    }
    // Копия хвоста массива: без удержания исходного массива и без возни со срезами
    List<String> args = Arrays.stream(parts).skip(1).toList();

    return new IncomingEvent.Command(channel, updateId, from, name, args);
  }

  /** Действие — часть данных кнопки до разделителя: "action:payload". */
  @NonNull
  private String actionIdOf(String data) {
    if (data == null) {
      throw new IllegalStateException("callback_query.data отсутствует");
    }
    int separator = data.indexOf(':');
    return separator < 0 ? data : data.substring(0, separator);
  }

  /** Ссылка на автора с fallback "unknown": from отсутствует в каналах и у анонимных админов. */
  @NonNull
  private ChannelUserRef refOf(Channel channel, TelegramUser user, String chatId) {
    if (user == null) {
      return new ChannelUserRef(channel, "unknown", chatId == null ? "unknown" : chatId, null);
    }
    return new ChannelUserRef(
        channel,
        Long.toString(user.id()),
        chatId == null ? "unknown" : chatId,
        displayNameOf(user));
  }

  /** Метка типа сообщения для Unsupported: по какому полю лежит контент. */
  @NonNull
  private String kindOf(@NonNull TelegramMessage message) {
    if (isPresent(message.document())) {
      return "document";
    }
    if (isPresent(message.sticker())) {
      return "sticker";
    }
    if (isPresent(message.photo())) {
      return "photo";
    }
    return "message";
  }

  /** NullNode и null обрабатываются одинаково. */
  private boolean isPresent(JsonNode node) {
    return node != null && !node.isNull();
  }

  /** Ссылка-заглушка для апдейтов без известного отправителя и чата. */
  @NonNull
  private ChannelUserRef unknownRef(Channel channel) {
    return new ChannelUserRef(channel, "unknown", "unknown", null);
  }

  /**
   * Имя для отображения: first + last, иначе username; результат может быть null — это допустимо.
   */
  private String displayNameOf(@NonNull TelegramUser user) {
    if (user.firstName() == null && user.lastName() == null) {
      return user.username();
    }
    if (user.firstName() == null) {
      return user.lastName();
    }
    if (user.lastName() == null) {
      return user.firstName();
    }
    return user.firstName() + " " + user.lastName();
  }
}
