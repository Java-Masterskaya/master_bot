package ru.yandex.masterbot.application.channel;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.channel.exception.ChannelNotAvailableException;
import ru.yandex.masterbot.application.channel.exception.UpdateSourceUnavailableException;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.UpdateSource;

/**
 * Реестр адаптеров подключённых мессенджеров.
 *
 * <p>Собирает адаптеры каналов и предоставляет ядру необходимые компоненты для отправки сообщений,
 * классификации ошибок и получения обновлений.
 *
 * <p>Доступны только каналы, включённые в конфигурации приложения.
 */
@Component
public class ChannelRegistry {

  private final Map<Channel, ChannelAdapter> adapters;
  private final AppProperties properties;

  public ChannelRegistry(Collection<ChannelAdapter> channelAdapters, AppProperties properties) {

    this.properties = Objects.requireNonNull(properties, "properties не должен быть null");

    Map<Channel, ChannelAdapter> registry = new EnumMap<>(Channel.class);

    for (ChannelAdapter adapter : channelAdapters) {
      Objects.requireNonNull(adapter, "ChannelAdapter не должен быть null");

      Channel channel =
          Objects.requireNonNull(adapter.channel(), "Канал адаптера не должен быть null");

      // Выключенные каналы не должны попадать в реестр.
      if (!isEnabled(channel)) {
        continue;
      }

      if (registry.putIfAbsent(channel, adapter) != null) {
        throw new IllegalStateException(
            "Для канала %s зарегистрировано несколько ChannelAdapter".formatted(channel));
      }
    }

    // Проверяем, что для каждого включённого канала существует адаптер.
    for (Channel channel : Channel.values()) {
      if (isEnabled(channel) && !registry.containsKey(channel)) {
        throw new IllegalStateException(
            "Канал %s включён в конфигурации, но для него не зарегистрирован ChannelAdapter"
                .formatted(channel));
      }
    }

    this.adapters = Collections.unmodifiableMap(registry);
  }

  /** Возвращает компонент отправки сообщений. */
  public MessengerSender sender(Channel channel) {
    return getRequired(channel).sender();
  }

  /** Возвращает описание возможностей канала. */
  public MessengerCapabilities capabilities(Channel channel) {
    return getRequired(channel).capabilities();
  }

  /** Возвращает классификатор ошибок отправки. */
  public SendErrorClassifier classifier(Channel channel) {
    return getRequired(channel).classifier();
  }

  /**
   * Возвращает источник входящих обновлений для polling-режима.
   *
   * @throws UpdateSourceUnavailableException если канал работает через webhook
   */
  public UpdateSource updateSource(Channel channel) {
    ChannelAdapter adapter = getRequired(channel);

    if (mode(channel) != AppProperties.Mode.POLLING) {
      throw new UpdateSourceUnavailableException(
          "Канал %s работает в режиме WEBHOOK и не предоставляет polling UpdateSource"
              .formatted(channel));
    }

    UpdateSource source = adapter.updateSource();

    if (source == null) {
      throw new UpdateSourceUnavailableException(
          "Для канала %s не зарегистрирован UpdateSource".formatted(channel));
    }

    return source;
  }

  /** Возвращает настроенный режим получения обновлений. */
  public AppProperties.Mode mode(Channel channel) {
    requireEnabled(channel);

    AppProperties.Mode mode = channelProperties(channel).mode();

    if (mode == null) {
      throw new IllegalStateException(
          "Для канала %s не задан режим получения обновлений".formatted(channel));
    }

    return mode;
  }

  /** Проверяет, зарегистрирован ли доступный адаптер канала. */
  public boolean contains(Channel channel) {
    return adapters.containsKey(Objects.requireNonNull(channel, "channel не должен быть null"));
  }

  /** Возвращает адаптер канала, если он зарегистрирован. */
  public Optional<ChannelAdapter> find(Channel channel) {
    return Optional.ofNullable(
        adapters.get(Objects.requireNonNull(channel, "channel не должен быть null")));
  }

  /** Возвращает все зарегистрированные адаптеры. */
  public Collection<ChannelAdapter> getAll() {
    return adapters.values();
  }

  /** Возвращает обязательный адаптер включённого канала. */
  public ChannelAdapter getRequired(Channel channel) {
    requireEnabled(channel);

    ChannelAdapter adapter = adapters.get(channel);

    if (adapter == null) {
      throw new ChannelNotAvailableException(
          "Канал %s включён, но его адаптер недоступен".formatted(channel));
    }

    return adapter;
  }

  /** Проверяет, что канал включён в конфигурации. */
  private void requireEnabled(Channel channel) {
    Objects.requireNonNull(channel, "channel не должен быть null");

    if (!isEnabled(channel)) {
      throw new ChannelNotAvailableException(
          "Канал %s отключён в конфигурации приложения".formatted(channel));
    }
  }

  /** Проверяет настройку enabled для указанного канала. */
  private boolean isEnabled(Channel channel) {
    return channelProperties(channel).enabled();
  }

  /** Возвращает настройки конкретного канала. */
  private AppProperties.Channel channelProperties(Channel channel) {
    return switch (channel) {
      case TELEGRAM -> properties.channels().telegram();
      case YANDEX360 -> properties.channels().yandex360();
    };
  }
}
