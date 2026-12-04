package ru.yandex.masterbot.port;

import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Распределённая блокировка polling-процесса для канала.
 *
 * <p>Гарантирует, что только один экземпляр приложения одновременно опрашивает конкретный канал.
 */
public interface ChannelLock {

  /**
   * Пытается получить блокировку канала.
   *
   * @return true, если блокировка получена или уже принадлежит этому экземпляру; false, если канал
   *     заблокирован другим экземпляром.
   */
  boolean tryAcquire(Channel channel);

  /** Освобождает блокировку, принадлежащую этому экземпляру. */
  void release(Channel channel);
}
