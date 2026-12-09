package ru.yandex.masterbot.adapter.health;

import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.PollingState;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Формирует health-статус polling-каналов для Spring Boot Actuator.
 *
 * <p>Показывает состояние каждого канала, включая факт удержания распределённой блокировки,
 * ожидание блокировки и время последнего успешного опроса.
 *
 * <p>Отключённые в конфигурации каналы отображаются в деталях со статусом UNKNOWN, но не влияют на
 * общий health-статус приложения.
 *
 * <p>Каналы в режиме WEBHOOK также отображаются со статусом UNKNOWN, но не влияют на общий статус,
 * поскольку этот индикатор проверяет только polling.
 *
 * <p>Экземпляр, ожидающий получения распределённой блокировки, считается находящимся в состоянии
 * STANDBY. При отсутствии предыдущих ошибок это состояние не влияет отрицательно на общий
 * health-статус.
 */
@Component("channels")
public class ChannelHealthIndicator implements HealthIndicator {

  private final ChannelPollingHealth pollingHealth;
  private final AppProperties appProperties;

  public ChannelHealthIndicator(ChannelPollingHealth pollingHealth, AppProperties appProperties) {
    this.pollingHealth = pollingHealth;
    this.appProperties = appProperties;
  }

  /**
   * Формирует общий health-статус polling-интеграций.
   *
   * <p>Приоритет общего статуса:
   *
   * <ul>
   *   <li>DOWN — хотя бы один учитываемый polling-канал имеет статус DOWN.
   *   <li>UNKNOWN — нет DOWN, но хотя бы один учитываемый polling-канал имеет статус UNKNOWN.
   *   <li>UP — все учитываемые polling-каналы имеют статус UP.
   * </ul>
   *
   * <p>Если нет включённых polling-каналов, общий статус UNKNOWN.
   *
   * <p>Отключённые каналы и каналы в режиме WEBHOOK не участвуют в расчёте общего статуса.
   *
   * <p>Отсутствие конфигурации канала учитывается как UNKNOWN.
   */
  @Override
  public Health health() {
    // Получаем единый снимок состояния всех каналов.
    Map<Channel, ChannelPollingHealth.ChannelSnapshot> snapshots = pollingHealth.snapshot();

    Health.Builder builder = Health.up();

    boolean hasDownChannel = false;
    boolean hasUnknownChannel = false;
    boolean hasPollingChannel = false;

    for (Channel channel : Channel.values()) {
      // Получаем настройки интеграции из конфигурации приложения.
      AppProperties.Channel channelProperties = getChannelProperties(channel);

      // Отсутствие конфигурации означает UNKNOWN и учитывается в общем статусе.
      if (channelProperties == null) {
        hasUnknownChannel = true;
        builder.withDetail(channel.name(), "UNKNOWN");
        continue;
      }

      // Отключённые каналы не участвуют в расчёте общего статуса.
      if (!channelProperties.enabled()) {
        builder.withDetail(
            channel.name(),
            Map.of(
                "status", PollingState.DISABLED.name(),
                "health", Status.UNKNOWN.getCode(),
                "enabled", false,
                "mode", channelProperties.mode().name()));

        continue;
      }

      // Webhook не проверяется этим индикатором.
      // Его UNKNOWN не должен влиять на общий polling-статус.
      if (channelProperties.mode() == AppProperties.Mode.WEBHOOK) {
        builder.withDetail(
            channel.name(),
            Map.of(
                "status", PollingState.WEBHOOK.name(),
                "health", Status.UNKNOWN.getCode(),
                "enabled", true,
                "mode", channelProperties.mode().name()));

        continue;
      }

      hasPollingChannel = true;
      ChannelPollingHealth.ChannelSnapshot snapshot = snapshots.get(channel);

      // Отсутствие состояния включённого polling-канала означает UNKNOWN.
      // Это состояние учитывается при расчёте общего статуса.
      if (snapshot == null) {
        hasUnknownChannel = true;

        builder.withDetail(
            channel.name(),
            Map.of(
                "status",
                PollingState.ACTIVE.name(),
                "health",
                Status.UNKNOWN.getCode(),
                "enabled",
                true,
                "mode",
                channelProperties.mode().name(),
                "running",
                false,
                "lockAcquired",
                false,
                "waitingForLock",
                false,
                "lastSuccessfulPoll",
                "never",
                "lastErrorAt",
                "never",
                "lastError",
                "none"));

        continue;
      }

      // Сначала определяем состояние polling с учётом enabled и mode,
      // затем на его основании вычисляем health-статус.
      PollingState pollingState = determinePollingState(channelProperties, snapshot);
      Status healthStatus = determineHealthStatus(pollingState, snapshot);

      // Учитываем состояние только включённых polling-каналов.
      if (Status.DOWN.equals(healthStatus)) {
        hasDownChannel = true;
      } else if (Status.UNKNOWN.equals(healthStatus)) {
        hasUnknownChannel = true;
      }

      // Добавляем подробную информацию о конкретном канале.
      // Она будет доступна в деталях Actuator health endpoint.
      builder.withDetail(
          channel.name(),
          Map.of(
              "status", pollingState.name(),
              "health", healthStatus.getCode(),
              "enabled", channelProperties.enabled(),
              "mode", channelProperties.mode().name(),
              "running", snapshot.running(),
              "lockAcquired", snapshot.lockAcquired(),
              "waitingForLock", snapshot.waitingForLock(),
              "lastSuccessfulPoll", formatInstant(snapshot.lastSuccessfulPoll()),
              "lastErrorAt", formatInstant(snapshot.lastErrorAt()),
              "lastError", snapshot.lastError() == null ? "none" : snapshot.lastError()));
    }

    // Определяем общий статус с приоритетом DOWN -> UNKNOWN -> UP.
    // Если нет ни одного включённого polling-канала, возвращаем UNKNOWN.
    if (hasDownChannel) {
      return builder.down().build();
    }

    if (hasUnknownChannel || !hasPollingChannel) {
      return builder.status(Status.UNKNOWN).build();
    }

    return builder.up().build();
  }

  /**
   * Определяет текущее состояние polling конкретного канала.
   *
   * <p>DISABLED — интеграция отключена в конфигурации. WEBHOOK — сообщения поступают через
   * HTTP-запросы, polling не используется. STANDBY — polling-поток работает, но ожидает получения
   * advisory lock. ACTIVE — канал должен выполнять polling на этом экземпляре приложения.
   */
  private PollingState determinePollingState(
      AppProperties.@NonNull Channel channelProperties,
      ChannelPollingHealth.ChannelSnapshot snapshot) {
    // Отключённая интеграция не требует запуска polling.
    if (!channelProperties.enabled()) {
      return PollingState.DISABLED;
    }

    // В режиме WEBHOOK polling-поток не запускается.
    // Его отсутствие не является признаком неисправности.
    if (channelProperties.mode() == AppProperties.Mode.WEBHOOK) {
      return PollingState.WEBHOOK;
    }

    // Поток работает, но advisory lock принадлежит другой реплике.
    // Это штатная ситуация при запуске нескольких экземпляров приложения.
    if (snapshot.running() && snapshot.waitingForLock()) {
      return PollingState.STANDBY;
    }

    // В остальных случаях включённый polling-канал должен работать
    // и проверяется как активный.
    return PollingState.ACTIVE;
  }

  /** Преобразует состояние polling в стандартный health-статус Spring Boot. */
  private Status determineHealthStatus(
      @NonNull PollingState pollingState, ChannelPollingHealth.ChannelSnapshot snapshot) {
    return switch (pollingState) {
      // Для отключённого канала и webhook-режима polling неприменим.
      case DISABLED, WEBHOOK -> Status.UNKNOWN;

      // Ожидание advisory lock — штатное состояние, если нет предыдущих ошибок.
      // После инфраструктурной ошибки статус остаётся DOWN до успешного polling.
      case STANDBY -> snapshot.lastError() == null ? Status.UP : Status.DOWN;

      // Активный polling проверяется по фактическому состоянию потока,
      // блокировки и результатам предыдущих циклов.
      case ACTIVE -> determineActiveHealthStatus(snapshot);
    };
  }

  /** Проверяет работоспособность активного polling-канала. */
  private Status determineActiveHealthStatus(
      ChannelPollingHealth.@NonNull ChannelSnapshot snapshot) {
    // Если polling-поток остановлен или advisory lock потерян,
    // текущий экземпляр не может выполнять опрос канала.
    if (!snapshot.running() || !snapshot.lockAcquired()) {
      return Status.DOWN;
    }

    // Последняя ошибка ещё не была компенсирована успешным опросом.
    if (snapshot.lastError() != null) {
      return Status.DOWN;
    }

    // Polling запущен, но ни одного успешного цикла ещё не было.
    // Пока недостаточно информации, чтобы подтвердить работоспособность.
    if (snapshot.lastSuccessfulPoll() == null) {
      return Status.UNKNOWN;
    }

    // Поток работает, лок удерживается, ошибок нет,
    // и ранее был успешно выполнен хотя бы один цикл опроса.
    return Status.UP;
  }

  /**
   * Возвращает конфигурацию интеграции по её каналу.
   *
   * <p>Настройки Telegram и Yandex 360 находятся внутри AppProperties.Channels.
   */
  private AppProperties.Channel getChannelProperties(@NonNull Channel channel) {
    return switch (channel) {
      case TELEGRAM -> appProperties.channels().telegram();
      case YANDEX360 -> appProperties.channels().yandex360();
    };
  }

  /**
   * Преобразует временную метку в ISO-8601.
   *
   * <p>Если событие ещё не происходило, возвращает "never".
   */
  @NonNull
  private String formatInstant(Instant instant) {
    return instant == null ? "never" : instant.toString();
  }
}
