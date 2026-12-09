package ru.yandex.masterbot.adapter.telegram;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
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

@Component
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramUpdateSource implements UpdateSource {

  private final TelegramClient client;

  public TelegramUpdateSource(TelegramClient client) {
    this.client = client;
  }

  /**
   * Возвращает канал, к которому относится этот источник обновлений. Используется polling lifecycle
   * для определения канала и его курсора.
   */
  @Override
  public Channel channel() {
    return Channel.TELEGRAM;
  }

  /**
   * Получает очередную пачку обновлений из Telegram и преобразует каждое обновление в единый формат
   * IncomingEvent.
   *
   * <p>Метод не сохраняет курсор. Он только возвращает nextCursor, а сохранением занимается
   * ChannelPollingLifecycle после успешной обработки всей пачки.
   *
   * @param cursor курсор последнего успешно обработанного обновления; пустая строка означает первый
   *     запрос
   */
  @Override
  public Batch fetch(String cursor) {
    Objects.requireNonNull(cursor, "курсор не должен быть null");

    // Telegram принимает offset — ID первого обновления,
    // которое нужно получить. Для первого запроса offset не передаём.
    Long offset = parseCursor(cursor);

    List<TelegramUpdate> updates = client.getUpdates(offset);

    // Преобразуем Telegram DTO в независимые от конкретного мессенджера события.
    List<IncomingEvent> events = updates.stream().map(this::mapEvent).toList();

    // Если обновлений нет, курсор остаётся прежним.
    // Это важно: пустой ответ не должен приводить к искусственному сдвигу.
    String nextCursor = cursor;

    if (!updates.isEmpty()) {
      // Telegram ожидает offset больше ID последнего полученного обновления.
      // Используем максимальный ID, чтобы не зависеть от порядка элементов в ответе.
      long maxUpdateId = updates.stream().mapToLong(TelegramUpdate::updateId).max().orElseThrow();

      // Math.addExact защищает от переполнения long.
      nextCursor = Long.toString(Math.addExact(maxUpdateId, 1));
    }

    return new Batch(events, nextCursor);
  }

  /**
   * Преобразует строковый курсор в offset Telegram API.
   *
   * <p>Пустой курсор означает отсутствие предыдущей позиции. Некорректный курсор нельзя молча
   * заменять нулём: это может привести к повторному чтению уже обработанных обновлений.
   */
  private @Nullable Long parseCursor(@NonNull String cursor) {
    if (cursor.isEmpty()) {
      return null;
    }

    if (!cursor.matches("[0-9]+")) {
      throw new IllegalArgumentException("Некорректный курсор Telegram: " + cursor);
    }

    return Long.valueOf(cursor);
  }

  /**
   * Определяет тип Telegram-обновления и преобразует его в соответствующий вариант IncomingEvent.
   *
   * <p>Telegram может присылать не только текстовые сообщения, но и нажатия inline-кнопок и другие
   * типы обновлений. Неизвестные или пока не поддерживаемые типы не теряются, а передаются как
   * Unsupported.
   */
  private IncomingEvent mapEvent(TelegramUpdate update) {
    Objects.requireNonNull(update, "обновление Telegram не должно быть null");

    String updateId = Long.toString(update.updateId());

    if (update.message() != null) {
      return mapMessage(updateId, update.message());
    }

    if (update.callbackQuery() != null) {
      return mapCallbackQuery(updateId, update.callbackQuery());
    }

    // Например, Telegram может прислать обновление другого типа,
    // обработка которого пока не реализована в приложении.
    return new IncomingEvent.Unsupported(
        Channel.TELEGRAM, updateId, unknownRef(), "unknown_update");
  }

  /**
   * Преобразует обычное сообщение Telegram.
   *
   * <p>Команды, начинающиеся с "/", преобразуются в Command. Остальные непустые сообщения
   * становятся Text. Сообщения без текста (фото, документы, стикеры и т. п.) передаются как
   * Unsupported с указанием типа содержимого.
   */
  private @NonNull IncomingEvent mapMessage(String updateId, @NonNull TelegramMessage message) {

    // У некоторых типов сообщений chat может отсутствовать.
    // В таком случае refOf использует безопасное значение "unknown".
    String chatId = message.chat() == null ? null : String.valueOf(message.chat().id());

    ChannelUserRef from = refOf(Channel.TELEGRAM, message.from(), chatId);

    String text = message.text();

    if (text == null || text.isBlank()) {
      return new IncomingEvent.Unsupported(Channel.TELEGRAM, updateId, from, kindOf(message));
    }

    // Убираем пробелы по краям, чтобы дальнейший разбор команды
    // и передача обычного текста не зависели от форматирования сообщения.
    String trimmed = text.strip();

    if (trimmed.startsWith("/")) {
      // Отделяем первый токен, чтобы проверить имя команды.
      // Например, "/start@my_bot hello" -> "start@my_bot".
      String commandToken = trimmed.split("\\s+", 2)[0].substring(1);

      // Telegram позволяет адресовать команду конкретному боту:
      // "/start@my_bot". Для приложения имя бота не является частью команды.
      int mentionIndex = commandToken.indexOf('@');
      if (mentionIndex >= 0) {
        commandToken = commandToken.substring(0, mentionIndex);
      }

      // Не создаём Command с пустым именем для сообщений "/" или "/ hello".
      // Такие сообщения остаются обычным текстом.
      if (!commandToken.isBlank()) {
        return toCommand(updateId, from, trimmed);
      }
    }

    return new IncomingEvent.Text(Channel.TELEGRAM, updateId, from, trimmed);
  }

  /**
   * Преобразует нажатие callback-кнопки.
   *
   * <p>В callback_data обычно передаётся идентификатор действия и дополнительные данные, например
   * "confirm:123".
   *
   * <p>Inline callback может не содержать обычного сообщения с chat. Пока такие события не
   * поддерживаются как обычные нажатия кнопок, поэтому они явно помечаются как Unsupported.
   */
  @NonNull
  private IncomingEvent mapCallbackQuery(
      String updateId, @NonNull TelegramCallbackQuery callbackQuery) {

    TelegramMessage message = callbackQuery.message();

    // Inline callback может содержать inline_message_id вместо message.
    // Без обычного chat нельзя корректно определить адресата ответа
    // в текущей модели ChannelUserRef.
    if (message == null || message.chat() == null) {
      return new IncomingEvent.Unsupported(
          Channel.TELEGRAM,
          updateId,
          refOf(Channel.TELEGRAM, callbackQuery.from(), null),
          "inline_callback_without_chat");
    }

    String chatId = String.valueOf(message.chat().id());

    ChannelUserRef from = refOf(Channel.TELEGRAM, callbackQuery.from(), chatId);

    String data = callbackQuery.data();

    // Telegram может прислать callback без данных.
    // Такое событие нельзя интерпретировать как нажатие конкретного действия.
    if (data == null || data.isBlank()) {
      return new IncomingEvent.Unsupported(
          Channel.TELEGRAM, updateId, from, "callback_without_data");
    }

    String actionId = actionIdOf(data);

    // Проверяем идентификатор отдельно: например, ":123" содержит данные,
    // но не содержит имени действия.
    if (actionId.isBlank()) {
      return new IncomingEvent.Unsupported(
          Channel.TELEGRAM, updateId, from, "invalid_callback_data");
    }

    return new IncomingEvent.ButtonPress(Channel.TELEGRAM, updateId, from, actionId, data);
  }

  /**
   * Разбирает текстовую команду Telegram.
   *
   * <p>Примеры: "/start" -> name = "start", args = [] "/help topic" -> name = "help", args =
   * ["topic"] "/start@bot" -> name = "start", args = []
   *
   * <p>Предполагается, что перед вызовом уже проверено наличие непустого имени команды.
   */
  private IncomingEvent.@NonNull Command toCommand(
      String updateId, ChannelUserRef from, @NonNull String text) {

    String[] parts = text.split("\\s+");

    String commandName = parts[0].substring(1);

    // Убираем упоминание бота, если оно присутствует.
    int mentionIndex = commandName.indexOf('@');
    if (mentionIndex >= 0) {
      commandName = commandName.substring(0, mentionIndex);
    }

    // Все элементы после имени команды считаются аргументами.
    List<String> args =
        parts.length > 1 ? Arrays.asList(parts).subList(1, parts.length) : List.of();

    return new IncomingEvent.Command(Channel.TELEGRAM, updateId, from, commandName, args);
  }

  /**
   * Извлекает идентификатор действия из callback_data.
   *
   * <p>Если разделителя ":" нет, вся строка считается actionId. Если разделитель есть, используется
   * часть до него: "confirm:123" -> "confirm".
   *
   * <p>Полное исходное значение при этом сохраняется в ButtonPress, чтобы обработчик мог
   * использовать дополнительные данные.
   */
  private @NonNull String actionIdOf(@NonNull String data) {
    int separatorIndex = data.indexOf(':');

    if (separatorIndex < 0) {
      return data;
    }

    return data.substring(0, separatorIndex);
  }

  /**
   * Создаёт внутреннее представление пользователя и чата.
   *
   * <p>externalId — идентификатор пользователя в Telegram. chatId — идентификатор чата, в который
   * нужно отправлять ответы.
   *
   * <p>Если Telegram не передал пользователя или чат, используем безопасное значение "unknown",
   * чтобы не получить null в модели входящего события.
   */
  private @NonNull ChannelUserRef refOf(Channel channel, TelegramUser user, String chatId) {

    String externalId = user == null ? "unknown" : String.valueOf(user.id());

    String displayName = displayNameOf(user);

    return new ChannelUserRef(
        channel, externalId, chatId == null ? "unknown" : chatId, displayName);
  }

  /**
   * Формирует отображаемое имя пользователя.
   *
   * <p>Приоритет: 1. Имя и фамилия. 2. Username. 3. Значение "Unknown", если данных нет.
   */
  private String displayNameOf(TelegramUser user) {
    if (user == null) {
      return "Unknown";
    }

    String firstName = user.firstName();
    String lastName = user.lastName();

    String fullName =
        Stream.of(firstName, lastName)
            .filter(Objects::nonNull)
            .filter(value -> !value.isBlank())
            .collect(Collectors.joining(" "));

    if (!fullName.isBlank()) {
      return fullName;
    }

    if (user.username() != null && !user.username().isBlank()) {
      return user.username();
    }

    return "Unknown";
  }

  /**
   * Определяет тип сообщения без текстового содержимого.
   *
   * <p>Это позволяет отличать основные неподдерживаемые типы контента в логах и при последующем
   * расширении обработки событий.
   */
  private @NonNull String kindOf(@NonNull TelegramMessage message) {
    if (message.document() != null) {
      return "document";
    }

    if (message.sticker() != null) {
      return "sticker";
    }

    if (message.photo() != null) {
      return "photo";
    }

    return "message_without_text";
  }

  /**
   * Создаёт техническую ссылку на неизвестного отправителя.
   *
   * <p>Используется для обновлений, в которых пока не удалось определить пользователя и чат.
   */
  @NonNull
  private ChannelUserRef unknownRef() {
    return new ChannelUserRef(Channel.TELEGRAM, "unknown", "unknown", "Unknown");
  }
}
