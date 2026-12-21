package ru.yandex.masterbot.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Типизированные настройки сервиса, загружаемые из конфигурации приложения. */
@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
    @Valid @NotNull Db db,
    @Valid @NotNull Token admin,
    @Valid @NotNull Token intake,
    @Valid @NotNull Nats nats,
    @Valid @NotNull Channels channels,
    @Valid @NotNull Polling polling,
    @Valid @NotNull ManagersChat managersChat,
    @Valid @NotNull Evaluation evaluation) {

  /** Настройки подключения к базе данных. */
  public record Db(String url, String username, String password) {
    @Override
    public @NonNull String toString() {
      return "Db[url=" + url + ", username=" + username + ", password=***]";
    }
  }

  /** Токен доступа для внутренних компонентов сервиса. */
  public record Token(String token) {
    @Override
    public @NonNull String toString() {
      return "Token[token=***]";
    }
  }

  /** Настройки подключения к NATS. */
  public record Nats(@NotNull String url, @Valid Stream stream, @Valid Consumer consumer) {
    public record Stream(String name, List<String> subjects) {}

    public record Consumer(String name, String filterSubject) {}
  }

  /** Настройки интеграций с мессенджерами. */
  public record Channels(@Valid @NotNull Channel telegram, @Valid @NotNull Channel yandex360) {

    /** Проверяет наличие токена Telegram, если интеграция включена. */
    @AssertTrue(message = "app.channels.telegram.token is required when telegram is enabled")
    public boolean isTelegramTokenConfigured() {
      return telegram == null || !telegram.enabled() || hasText(telegram.token());
    }

    /** Проверяет наличие базового URL Telegram, если интеграция включена. */
    @AssertTrue(message = "app.channels.telegram.base-url is required when telegram is enabled")
    public boolean isTelegramBaseUrlConfigured() {
      return telegram == null || !telegram.enabled() || hasText(telegram.baseUrl());
    }

    /** Проверяет наличие токена Yandex 360, если интеграция включена. */
    @AssertTrue(message = "app.channels.yandex360.token is required when yandex360 is enabled")
    public boolean isYandex360TokenConfigured() {
      return yandex360 == null || !yandex360.enabled() || hasText(yandex360.token());
    }

    /** Проверяет наличие базового URL Yandex 360, если интеграция включена. */
    @AssertTrue(message = "app.channels.yandex360.base-url is required when yandex360 is enabled")
    public boolean isYandex360BaseUrlConfigured() {
      return yandex360 == null || !yandex360.enabled() || hasText(yandex360.baseUrl());
    }

    /** Проверяет, что строка содержит непустое значение. */
    private static boolean hasText(String value) {
      return value != null && !value.isBlank();
    }
  }

  /** Общие настройки подключения к мессенджеру. */
  public record Channel(
      boolean enabled, String baseUrl, String token, @DefaultValue("POLLING") Mode mode) {
    @Override
    public @NonNull String toString() {
      return "Channel[enabled="
          + enabled
          + ", baseUrl="
          + baseUrl
          + ", token=***, mode="
          + mode
          + "]";
    }
  }

  /** Режим получения сообщений от мессенджера. */
  public enum Mode {
    /** Получение сообщений периодическими запросами. */
    POLLING,
    /** Получение сообщений через входящие HTTP-запросы. */
    WEBHOOK
  }

  /** Настройки общего polling-механизма. */
  public record Polling(
      Duration initialBackoff,
      Duration maxBackoff,
      Duration idleDelay,
      Duration stopTimeout,
      double backoffJitter) {

    public Polling {
      if (initialBackoff == null || initialBackoff.isNegative() || initialBackoff.isZero()) {
        throw new IllegalArgumentException("initialBackoff must be positive");
      }

      if (maxBackoff == null || maxBackoff.compareTo(initialBackoff) < 0) {
        throw new IllegalArgumentException(
            "maxBackoff must be greater than or equal to initialBackoff");
      }

      if (idleDelay == null || idleDelay.isNegative() || idleDelay.isZero()) {
        throw new IllegalArgumentException("idleDelay must be positive");
      }

      if (stopTimeout == null || stopTimeout.isNegative() || stopTimeout.isZero()) {
        throw new IllegalArgumentException("stopTimeout must be positive");
      }

      if (!Double.isFinite(backoffJitter) || backoffJitter < 0.0 || backoffJitter > 1.0) {
        throw new IllegalArgumentException("backoffJitter must be between 0 and 1");
      }
    }
  }

  public record ManagersChat(String channel, String chatId) {

    /** Проверяет канал, если уведомления менеджерам включены адресом чата. */
    @AssertTrue(message = "app.managers-chat.channel must be known when chat-id is nonempty")
    public boolean isChannelKnown() {
      if (chatId == null || chatId.isBlank()) {
        return true;
      }
      if (channel == null) {
        return false;
      }
      return switch (channel.toUpperCase(Locale.ROOT)) {
        case "TELEGRAM", "YANDEX360", "TELEMOST" -> true;
        default -> false;
      };
    }
  }

  /** Настройки модуля оценки. */
  public record Evaluation(boolean enabled) {}
}
