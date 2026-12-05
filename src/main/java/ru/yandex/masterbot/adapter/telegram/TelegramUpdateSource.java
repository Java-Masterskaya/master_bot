package ru.yandex.masterbot.adapter.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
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

  /**
   * Получает пачку апдейтов Telegram и преобразует их в события. Курсор возвращается вызывающему
   * коду и сохраняется только после обработки всей пачки.
   */
  @Override
  public Batch fetch(String cursor) {
    Objects.requireNonNull(cursor, "курсор не должен быть null");

    Long offset = parseCursor(cursor);

    // Долгий опрос: таймаут настраивается в TelegramClient.
    List<TelegramUpdate> updates = client.getUpdates(offset);

    List<IncomingEvent> events = updates.stream().map(this::mapEvent).toList();

    String nextCursor = cursor;
    if (!updates.isEmpty()) {
      long maxId = updates.stream().mapToLong(TelegramUpdate::updateId).max().orElseThrow();

      nextCursor = Long.toString(Math.addExact(maxId, 1));
    }

    return new Batch(events, nextCursor);
  }

  /** Преобразует курсор Telegram в offset. */
  private Long parseCursor(String cursor) {
    if (cursor.isEmpty()) {
      return null;
    }

    if (!cursor.matches("[0-9]+")) {
      throw new IllegalArgumentException("Некорректный курсор Telegram");
    }

    return Long.valueOf(cursor);
  }

  /** Преобразует апдейт Telegram в соответствующее событие приложения. */
  private @NonNull IncomingEvent mapEvent(@NonNull TelegramUpdate update) {
    Channel channel = Channel.TELEGRAM;
    String updateId = Long.toString(update.updateId());

    // Обычное сообщение пользователя.
    TelegramMessage message = update.message();

    if (message != null) {
      // Идентификатор чата используем как адрес получателя ответа.
      // Если отправитель отсутствует (например, анонимный администратор),
      // refOf вернёт пользователя с идентификатором "unknown".
      ChannelUserRef from = refOf(channel, message.from(), String.valueOf(message.chat().id()));

      String text = message.text();

      // Сообщения без текста (фото, документы, стикеры и другие вложения)
      // не отбрасываем, а сохраняем как Unsupported с указанием типа контента.
      if (text == null || text.isBlank()) {
        return new IncomingEvent.Unsupported(channel, updateId, from, kindOf(message));
      }

      // Убираем пробелы по краям, чтобы корректно распознавать команды
      // и передавать в обработчик уже очищенный текст.
      String trimmed = text.strip();

      // Сообщения, начинающиеся с "/", интерпретируем как команды бота.
      if (trimmed.startsWith("/")) {
        return toCommand(channel, updateId, from, trimmed);
      }

      // Обычное текстовое сообщение.
      return new IncomingEvent.Text(channel, updateId, from, trimmed);
    }

    // Нажатие inline-кнопки.
    TelegramCallbackQuery callback = update.callbackQuery();

    if (callback != null) {
      // У callback_query может отсутствовать исходное сообщение,
      // например при нажатии кнопки в inline-режиме.
      TelegramMessage origin = callback.message();

      // Если исходное сообщение или чат недоступны, chatId будет null.
      // refOf заменит его на "unknown".
      String chatId =
          origin == null || origin.chat() == null ? null : String.valueOf(origin.chat().id());

      // Отправителем нажатия является пользователь callback_query,
      // а не автор исходного сообщения с кнопкой.
      ChannelUserRef from = refOf(channel, callback.from(), chatId);

      String data = callback.data();

      // У некоторых callback_query (например, game-кнопок) data отсутствует.
      // Фиксируем такой апдейт как Unsupported, чтобы не потерять updateId
      // и не остановить обработку всей пачки.
      if (data == null) {
        return new IncomingEvent.Unsupported(channel, updateId, from, "callback_without_data");
      }

      // Из callback data извлекаем идентификатор действия.
      // Полное значение data также сохраняем для дальнейшей обработки payload.
      return new IncomingEvent.ButtonPress(channel, updateId, from, actionIdOf(data), data);
    }

    // Неизвестный тип апдейта. Например, новый тип Telegram API,
    // который пока не поддерживается нашим маппингом.
    // Возвращаем Unsupported, чтобы апдейт не потерялся бесследно.
    return new IncomingEvent.Unsupported(channel, updateId, unknownRef(channel), "unknown");
  }

  /** Разбирает "/команда arg1 arg2" на имя без слэша и список аргументов. */
  @NonNull
  private IncomingEvent toCommand(
      Channel channel, String updateId, ChannelUserRef from, @NonNull String text) {

    String[] parts = text.split("\\s+");
    String name = parts[0].substring(1);

    // Telegram добавляет mention бота в группах: "/start@my_bot".
    int mentionIndex = name.indexOf('@');
    if (mentionIndex >= 0) {
      name = name.substring(0, mentionIndex);
    }

    List<String> args = Arrays.stream(parts).skip(1).toList();

    return new IncomingEvent.Command(channel, updateId, from, name, args);
  }

  /** Действие — часть данных кнопки до разделителя: "action:payload". */
  @NonNull
  private String actionIdOf(@NonNull String data) {
    int separator = data.indexOf(':');
    return separator < 0 ? data : data.substring(0, separator);
  }

  /** Ссылка на автора с fallback "unknown". */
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

  /** Метка типа сообщения для Unsupported. */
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

  /** Имя для отображения: first + last, иначе username. */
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
