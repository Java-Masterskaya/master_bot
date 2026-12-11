package ru.yandex.masterbot.adapter.yandex360;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.adapter.yandex360.dto.UpdatesResponse;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexChat;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexUpdate;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexUser;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

@Component
@Qualifier("yandexUpdateSource")
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexUpdateSource implements UpdateSource {

  /** Количество обновлений, запрашиваемых за один запрос к API. */
  private static final int BATCH_SIZE = 25;

  private final YandexClient client;

  public YandexUpdateSource(YandexClient client) {
    this.client = client;
  }

  /**
   * Возвращает канал, к которому относится источник обновлений. Используется polling lifecycle для
   * выбора курсора и блокировки канала.
   */
  @Override
  public Channel channel() {
    return Channel.YANDEX360;
  }

  /**
   * Получает пачку обновлений из Yandex Messenger и преобразует их в единый формат IncomingEvent.
   *
   * <p>Адаптер не сохраняет курсор самостоятельно. Он только возвращает nextCursor, который
   * ChannelPollingLifecycle сохранит после успешной обработки всей пачки.
   *
   * @param cursor курсор последнего успешно обработанного обновления; пустая строка означает первый
   *     запрос
   */
  @Override
  public Batch fetch(String cursor) {
    Objects.requireNonNull(cursor, "курсор не должен быть null");

    // Для первого запроса используется offset = 0.
    long offset = parseOffset(cursor);

    UpdatesResponse response = client.getUpdates(offset, BATCH_SIZE);

    if (response == null) {
      throw new IllegalStateException("Яндекс API вернул пустой ответ");
    }

    // Если API вернул null вместо списка, считаем, что обновлений нет.
    List<YandexUpdate> updates = response.updates() == null ? List.of() : response.updates();

    // Проверяем структуру ответа до преобразования событий.
    // update_id необходим для идентификации события и вычисления курсора.
    for (YandexUpdate update : updates) {
      Objects.requireNonNull(update, "обновление Яндекс 360 не должно быть null");

      Objects.requireNonNull(update.updateId(), "update_id не должен быть null");
    }

    // Преобразуем DTO API в независимые от конкретного мессенджера события.
    List<IncomingEvent> events = updates.stream().map(this::mapEvent).toList();

    // При отсутствии новых обновлений сохраняем прежнюю позицию.
    String nextCursor = cursor;

    if (!updates.isEmpty()) {
      // Используем максимальный update_id, а не последний элемент списка,
      // чтобы не зависеть от порядка обновлений в ответе API.
      long maxUpdateId = updates.stream().mapToLong(YandexUpdate::updateId).max().orElseThrow();

      // Следующий offset должен быть больше максимального полученного update_id.
      // Math.addExact защищает от переполнения long.
      nextCursor = Long.toString(Math.addExact(maxUpdateId, 1));
    }

    return new Batch(events, nextCursor);
  }

  /**
   * Преобразует строковый курсор в числовой offset Yandex Messenger API.
   *
   * <p>Пустая строка соответствует начальному offset = 0. Некорректный курсор приводит к
   * исключению, а не к автоматическому возврату в начало истории обновлений.
   */
  private long parseOffset(@NonNull String cursor) {
    if (cursor.isEmpty()) {
      return 0L;
    }

    if (!cursor.matches("[0-9]+")) {
      throw new IllegalArgumentException("Некорректный курсор Яндекс 360: " + cursor);
    }

    return Long.parseLong(cursor);
  }

  /**
   * Определяет тип обновления и преобразует его в соответствующий вариант IncomingEvent.
   *
   * <p>Текстовые сообщения преобразуются в Text или Command. Обновления без текста передаются как
   * Unsupported, чтобы они не терялись и могли быть обработаны в будущем.
   */
  private @NonNull IncomingEvent mapEvent(@NonNull YandexUpdate update) {
    String updateId = Long.toString(update.updateId());

    ChannelUserRef from = refOf(update);

    String text = update.text();

    if (text == null || text.isBlank()) {
      return new IncomingEvent.Unsupported(
          Channel.YANDEX360, updateId, from, "non_text_or_unsupported_update");
    }

    String trimmed = text.strip();

    // Сообщения, начинающиеся с "/", рассматриваются как команды.
    if (trimmed.startsWith("/")) {
      String commandToken = trimmed.split("\\s+", 2)[0].substring(1);

      // Не создаём Command с пустым именем для сообщения "/".
      if (!commandToken.isBlank()) {
        return toCommand(updateId, from, trimmed);
      }
    }

    return new IncomingEvent.Text(Channel.YANDEX360, updateId, from, trimmed);
  }

  /**
   * Преобразует текст команды в IncomingEvent.Command.
   *
   * <p>Например: "/start" -> name = "start", args = [] "/help topic" -> name = "help", args =
   * ["topic"]
   *
   * <p>Все элементы после имени команды считаются аргументами.
   */
  private IncomingEvent.@NonNull Command toCommand(
      String updateId, ChannelUserRef from, @NonNull String text) {

    String[] parts = text.split("\\s+");

    String commandName = parts[0].substring(1);

    List<String> args =
        parts.length > 1 ? Arrays.asList(parts).subList(1, parts.length) : List.of();

    return new IncomingEvent.Command(Channel.YANDEX360, updateId, from, commandName, args);
  }

  /**
   * Создаёт внутреннее представление отправителя и чата.
   *
   * <p>Использует DTO YandexUpdate и YandexUser: - id пользователя — внешний идентификатор; -
   * displayName — отображаемое имя; - login — запасной вариант отображаемого имени; - id чата —
   * адрес, на который отправляются ответы.
   */
  @NonNull
  private ChannelUserRef refOf(@NonNull YandexUpdate update) {
    YandexUser user = update.from();
    YandexChat chat = update.chat();

    String externalId = user == null || user.id() == null ? "unknown" : user.id();

    String chatId = chat == null || chat.id() == null ? "unknown" : chat.id();

    return new ChannelUserRef(Channel.YANDEX360, externalId, chatId, displayNameOf(user));
  }

  /**
   * Формирует отображаемое имя пользователя.
   *
   * <p>Приоритет: 1. displayName; 2. login; 3. id; 4. "Unknown", если информация отсутствует.
   */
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
