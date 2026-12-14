package ru.yandex.masterbot.adapter.telegram.webhook;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

/** Проверяет секрет до чтения тела запроса. */
public class TelegramWebhookSecretFilter extends OncePerRequestFilter {
  private final byte[] secret;

  public TelegramWebhookSecretFilter(String secret) {
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
  }

  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull FilterChain chain)
      throws ServletException, IOException {
    List<String> values = Collections.list(request.getHeaders("X-Telegram-Bot-Api-Secret-Token"));
    if (values.size() != 1
        || !MessageDigest.isEqual(secret, values.getFirst().getBytes(StandardCharsets.UTF_8))) {
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      return;
    }
    chain.doFilter(request, response);
  }
}
