package ru.yandex.masterbot.port;

import org.jspecify.annotations.Nullable;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Объединяет компоненты интеграции с конкретным мессенджером.
 *
 * <p>Адаптер предоставляет ядру средства отправки сообщений, описания возможностей канала,
 * классификации ошибок отправки и получения входящих обновлений.
 *
 * <p>Реализация адаптера не должна содержать бизнес-логику приложения.
 */
public interface ChannelAdapter {

  /** Возвращает канал, обслуживаемый адаптером. */
  Channel channel();

  /** Возвращает компонент отправки сообщений. */
  MessengerSender sender();

  /** Возвращает возможности канала. */
  MessengerCapabilities capabilities();

  /** Возвращает классификатор ошибок отправки. */
  SendErrorClassifier classifier();

  /**
   * Возвращает источник входящих обновлений.
   *
   * <p>Может отсутствовать, если канал работает исключительно через webhook.
   */
  @Nullable UpdateSource updateSource();
}
