package ru.yandex.masterbot.adapter.telegram;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.config.TelegramPollingCondition;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.UpdateSource;

@Component
@Qualifier("telegramUpdateSource")
@Conditional(TelegramPollingCondition.class)
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramUpdateSource implements UpdateSource {

  private final TelegramClient client;
  private final TelegramUpdateProcessor processor;
  private boolean webhookDeleted;

  public TelegramUpdateSource(TelegramClient client, TelegramUpdateProcessor processor) {
    this.client = client;
    this.processor = processor;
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
   * <p>Перед первым getUpdates успешно удаляет webhook. При ошибке удаление повторяется следующим
   * вызовом fetch через существующий backoff CH-02.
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

    if (!webhookDeleted) {
      try {
        client.deleteWebhook();
      } catch (RuntimeException exception) {
        // Повтор выполнит CH-02;
        // исходная ошибка намеренно не передается, она может содержать секретные данные
        throw new IllegalStateException("Telegram webhook deletion failed");
      }
      webhookDeleted = true;
    }

    List<TelegramUpdate> updates = client.getUpdates(offset);

    // Преобразуем Telegram DTO в независимые от конкретного мессенджера события.
    List<IncomingEvent> events =
        updates.stream().flatMap(update -> processor.process(update).stream()).toList();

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
}
