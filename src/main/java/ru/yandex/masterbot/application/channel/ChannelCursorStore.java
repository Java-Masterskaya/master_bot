package ru.yandex.masterbot.application.channel;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Хранилище курсоров для каналов мессенджеров.
 *
 * <p>Для каждого канала хранится один курсор, позволяющий продолжить получение событий с последней
 * подтверждённой позиции.
 */
public interface ChannelCursorStore {

  /**
   * Возвращает текущий курсор канала.
   *
   * @param channel канал
   * @return сохранённый курсор или null, если он ещё не сохранён
   */
  @Nullable String get(@NonNull Channel channel);

  /**
   * Сохраняет новый курсор канала.
   *
   * <p>Операция должна быть атомарной.
   *
   * @param channel канал
   * @param cursor новый курсор, не null
   */
  void save(@NonNull Channel channel, @NonNull String cursor);
}
