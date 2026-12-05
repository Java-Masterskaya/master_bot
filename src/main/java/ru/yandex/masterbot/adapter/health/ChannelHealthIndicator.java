package ru.yandex.masterbot.adapter.health;

import java.util.Map;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth.ChannelSnapshot;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;

@Component("channels")
public class ChannelHealthIndicator implements HealthIndicator {

  private final ChannelPollingHealth pollingHealth;
  private final AppProperties appProperties;

  public ChannelHealthIndicator(ChannelPollingHealth pollingHealth, AppProperties appProperties) {
    this.pollingHealth = pollingHealth;
    this.appProperties = appProperties;
  }

  @Override
  public Health health() {
    Map<Channel, ChannelSnapshot> channels = pollingHealth.snapshot();

    Health.Builder builder = Health.up();

    channels.forEach((channel, status) -> {
      boolean enabled = isEnabled(channel);

      // Показываем состояние всех каналов, но учитываем конфигурацию:
      // отключённый канал не является ошибкой приложения.
      builder.withDetail(
          channel.name(),
          Map.of(
              "enabled",
              enabled,
              "running",
              status.running(),
              "lockAcquired",
              status.lockAcquired(),
              "lastSuccessfulPoll",
              status.lastSuccessfulPoll() == null
                  ? "never"
                  : status.lastSuccessfulPoll().toString(),
              "lastErrorAt",
              status.lastErrorAt() == null ? "none" : status.lastErrorAt().toString(),
              "lastError",
              status.lastError() == null ? "none" : status.lastError()));
    });

    return builder.build();
  }

  private boolean isEnabled(Channel channel) {
    return switch (channel) {
      case TELEGRAM -> appProperties.channels().telegram().enabled();
      case YANDEX360 -> appProperties.channels().yandex360().enabled();
    };
  }
}
