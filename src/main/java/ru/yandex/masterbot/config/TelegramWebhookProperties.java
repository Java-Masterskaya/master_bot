package ru.yandex.masterbot.config;

import jakarta.validation.constraints.AssertTrue;
import java.net.URI;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;

/** Настройки публичного webhook; проверяются только в режиме webhook. */
@Validated
@Conditional(TelegramWebhookCondition.class)
@ConfigurationProperties("app.channels.telegram.webhook")
public record TelegramWebhookProperties(String url, String secretToken) {
  @AssertTrue(message = "Telegram webhook requires an HTTPS URL with a supported port")
  public boolean isUrlValid() {
    try {
      URI uri = URI.create(url == null ? "" : url);
      return "https".equalsIgnoreCase(uri.getScheme())
          && uri.getHost() != null
          && uri.getUserInfo() == null
          && uri.getFragment() == null
          && Set.of(-1, 443, 80, 88, 8443).contains(uri.getPort());
    } catch (IllegalArgumentException exception) {
      return false;
    }
  }

  @AssertTrue(message = "Telegram webhook requires a secret of 1-256 allowed characters")
  public boolean isSecretValid() {
    return secretToken != null && secretToken.matches("[A-Za-z0-9_-]{1,256}");
  }

  @Override
  public @NonNull String toString() {
    return "TelegramWebhookProperties[url=***, secretToken=***]";
  }
}
