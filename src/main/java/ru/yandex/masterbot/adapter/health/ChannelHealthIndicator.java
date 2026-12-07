package ru.yandex.masterbot.adapter.health;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth.ChannelSnapshot;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Формирует health-статус polling-каналов для Spring Boot Actuator.
 *
 * <p>Показывает состояние каждого канала, включая факт удержания распределённой блокировки и время
 * последнего успешного опроса.
 *
 * <p>Отключённые в конфигурации каналы отображаются в деталях, но не влияют на общий health-статус
 * приложения.
 */
@Component("channels")
public class ChannelHealthIndicator implements HealthIndicator {

  private final ChannelPollingHealth pollingHealth;
  private final AppProperties appProperties;

  public ChannelHealthIndicator(ChannelPollingHealth pollingHealth, AppProperties appProperties) {

    this.pollingHealth = Objects.requireNonNull(pollingHealth);
    this.appProperties = Objects.requireNonNull(appProperties);
  }

  @Override
  public Health health() {
    // Получаем единый снимок состояния, чтобы все детали
    // формировались на основе одного согласованного состояния.
    Map<Channel, ChannelSnapshot> channels = pollingHealth.snapshot();

    Health.Builder builder = Health.up();

    // Общий статус становится DOWN, если хотя бы один включённый
    // канал находится в некорректном состоянии.
    boolean allEnabledChannelsHealthy = true;

    for (Map.Entry<Channel, ChannelSnapshot> entry : channels.entrySet()) {
      Channel channel = entry.getKey();
      ChannelSnapshot status = entry.getValue();

      boolean enabled = isEnabled(channel);

      // Вычисляем состояние конкретного канала.
      Status channelStatus = determineStatus(enabled, status);

      if (enabled && !Status.UP.equals(channelStatus)) {
        allEnabledChannelsHealthy = false;
      }

      // Добавляем подробную информацию о канале в Actuator.
      builder.withDetail(
          channel.name(),
          Map.of(
              "status",
              channelStatus.getCode(),
              "enabled",
              enabled,
              "running",
              status.running(),
              "lockAcquired",
              status.lockAcquired(),
              "lastSuccessfulPoll",
              formatInstant(status.lastSuccessfulPoll()),
              "lastErrorAt",
              formatInstant(status.lastErrorAt()),
              "lastError",
              status.lastError() == null ? "none" : status.lastError()));
    }

    // Если хотя бы один включённый канал неисправен,
    // общий статус channels будет DOWN.
    if (!allEnabledChannelsHealthy) {
      builder.down();
    }

    return builder.build();
  }

  /**
   * Определяет health-статус отдельного канала.
   *
   * <p>Отключённый канал не считается ошибкой.
   */
  private Status determineStatus(boolean enabled, ChannelSnapshot status) {
    if (!enabled) {
      return Status.UNKNOWN;
    }

    // Polling-поток должен быть запущен.
    if (!status.running()) {
      return Status.DOWN;
    }

    // Текущий экземпляр должен удерживать блокировку канала.
    if (!status.lockAcquired()) {
      return Status.DOWN;
    }

    // Пока не было ни одного успешного опроса,
    // работоспособность канала ещё не подтверждена.
    if (status.lastSuccessfulPoll() == null) {
      return Status.UNKNOWN;
    }

    // Последняя ошибка не была очищена успешным опросом.
    if (status.lastError() != null) {
      return Status.DOWN;
    }

    return Status.UP;
  }

  /** Проверяет, включён ли канал в конфигурации приложения. */
  private boolean isEnabled(@NonNull Channel channel) {
    return switch (channel) {
      case TELEGRAM -> appProperties.channels().telegram().enabled();
      case YANDEX360 -> appProperties.channels().yandex360().enabled();
    };
  }

  /**
   * Преобразует время в строку для Actuator.
   *
   * <p>Если успешных опросов или ошибок ещё не было, возвращает значение never.
   */
  @NonNull
  private String formatInstant(Instant instant) {
    return instant == null ? "never" : instant.toString();
  }
}
