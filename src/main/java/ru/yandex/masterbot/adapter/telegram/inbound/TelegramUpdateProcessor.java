package ru.yandex.masterbot.adapter.telegram.inbound;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramCallbackQuery;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramMessage;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUser;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;

/** Обрабатывает обновление для polling и webhook: подтверждает callback и читает данные кнопки. */
public class TelegramUpdateProcessor {
  private static final Logger log = LoggerFactory.getLogger(TelegramUpdateProcessor.class);
  private static final Pattern TOKEN_PATTERN =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private final TelegramClient client;
  private final ButtonPayloadStore payloadStore;

  public TelegramUpdateProcessor(TelegramClient client, ButtonPayloadStore payloadStore) {
    this.client = client;
    this.payloadStore = payloadStore;
  }

  /**
   * Преобразует апдейт Telegram в соответствующее событие приложения. Неподдерживаемые источники
   * пропускает, ошибки хранилища не подавляет.
   */
  public Optional<IncomingEvent> process(TelegramUpdate update) {
    Channel channel = Channel.TELEGRAM;
    String updateId = Long.toString(update.updateId());

    // Нажатие inline-кнопки.
    TelegramCallbackQuery callback = update.callbackQuery();

    if (callback != null) {
      return processCallback(channel, updateId, callback);
    }

    // Обычное сообщение пользователя.
    TelegramMessage message = update.message();

    if (message != null) {
      if (!isPrivate(message) || message.from() == null) {
        return Optional.empty();
      }

      // Идентификатор чата используем как адрес получателя ответа.
      ChannelUserRef from = refOf(channel, message.from(), String.valueOf(message.chat().id()));
      String text = message.text();

      // Сообщения без текста (фото, документы, стикеры и другие вложения)
      // не отбрасываем, а сохраняем как Unsupported с указанием типа контента.
      if (text == null) {
        return Optional.of(new IncomingEvent.Unsupported(channel, updateId, from, kindOf(message)));
      }

      // Обычное текстовое сообщение сохраняем без обрезки пробелов.
      // Проверка пустого ответа остаётся в диалоговой FSM.
      return Optional.of(processText(channel, updateId, from, text));
    }

    // Неизвестный тип апдейта. Например, новый тип Telegram API,
    // который пока не поддерживается нашим маппингом.
    // Пропускаем событие; источник учтёт updateId при вычислении курсора.
    return Optional.empty();
  }

  private IncomingEvent processText(
      Channel channel, String updateId, ChannelUserRef from, String text) {
    // Сообщения, начинающиеся с "/", интерпретируем как команды бота.
    if (text.startsWith("/")) {
      // У команды убираем пробелы по краям, не меняя обычные текстовые ответы.
      return toCommand(channel, updateId, from, text.strip());
    }

    // Обычное текстовое сообщение.
    return new IncomingEvent.Text(channel, updateId, from, text);
  }

  /** Разбирает "/команда arg1 arg2" на имя без слэша и список аргументов. */
  @NonNull
  private IncomingEvent toCommand(
      Channel channel, String updateId, ChannelUserRef from, @NonNull String text) {

    String[] parts = text.split("\\s+");
    String name = parts[0].substring(1);

    // Команда может содержать mention бота: "/start@my_bot".
    int mentionIndex = name.indexOf('@');
    if (mentionIndex >= 0) {
      name = name.substring(0, mentionIndex);
    }

    if (name.isEmpty()) {
      return new IncomingEvent.Unsupported(channel, updateId, from, "command");
    }

    List<String> args = Arrays.stream(parts).skip(1).toList();

    return new IncomingEvent.Command(channel, updateId, from, name, args);
  }

  private Optional<IncomingEvent> processCallback(
      Channel channel, String updateId, TelegramCallbackQuery callback) {
    if (callback.id() != null && !callback.id().isBlank()) {
      try {
        client.answerCallbackQuery(callback.id());
      } catch (TelegramApiException exception) {
        // Подтверждение влияет на индикатор Telegram, но не отменяет действие пользователя.
        log.warn(
            "Не удалось подтвердить callback Telegram: kind={}, status={}, code={}",
            exception.getKind(),
            exception.getHttpStatus(),
            exception.getErrorCode());
      }
    }

    // У callback_query может отсутствовать исходное сообщение,
    // например при нажатии кнопки в inline-режиме.
    TelegramMessage origin = callback.message();

    // Без private-чата и отправителя нельзя создать адресуемое событие ядра.
    if (!isPrivate(origin) || callback.from() == null) {
      return Optional.empty();
    }

    String data = callback.data();

    // У некоторых callback_query (например, game-кнопок) data отсутствует.
    // Нажатие без канонического UUID-токена пропускаем.
    if (data == null || !TOKEN_PATTERN.matcher(data).matches()) {
      return Optional.empty();
    }

    // Отправителем нажатия является пользователь callback_query,
    // а не автор исходного сообщения с кнопкой.
    ChannelUserRef from = refOf(channel, callback.from(), String.valueOf(origin.chat().id()));
    Target target = new Target(channel, from.chatId());

    // Действие и полный payload читаем из БД только для исходного канала и чата.
    return payloadStore
        .find(target, data)
        .map(stored ->
            new IncomingEvent.ButtonPress(
                channel, updateId, from, stored.actionId(), stored.payload()));
  }

  private static boolean isPrivate(TelegramMessage message) {
    return message != null && message.chat() != null && "private".equals(message.chat().type());
  }

  /** Ссылка на автора с известными идентификаторами пользователя и чата. */
  @NonNull
  private ChannelUserRef refOf(
      Channel channel, @NonNull TelegramUser user, @NonNull String chatId) {
    return new ChannelUserRef(channel, Long.toString(user.id()), chatId, displayNameOf(user));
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
