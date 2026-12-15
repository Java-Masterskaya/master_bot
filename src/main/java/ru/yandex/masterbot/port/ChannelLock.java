package ru.yandex.masterbot.port;

import org.jspecify.annotations.NonNull;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Управляет распределённой блокировкой polling-канала.
 *
 * <p>Блокировка должна удерживаться на протяжении всего polling-цикла.
 */
public interface ChannelLock {

  /**
   * Пытается получить блокировку указанного канала.
   *
   * @return true, если блокировка получена текущим экземпляром
   */
  boolean tryAcquire(@NonNull Channel channel);

  /**
   * Проверяет, удерживается ли блокировка текущим экземпляром.
   *
   * @return true, если текущая PostgreSQL-сессия продолжает владеть блокировкой
   */
  boolean isHeld(@NonNull Channel channel);

  /** Освобождает блокировку указанного канала. */
  void release(@NonNull Channel channel);
}
