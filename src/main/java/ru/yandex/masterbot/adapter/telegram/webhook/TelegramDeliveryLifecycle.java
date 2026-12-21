package ru.yandex.masterbot.adapter.telegram.webhook;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.config.TelegramWebhookProperties;
import ru.yandex.masterbot.domain.channel.Channel;

/** Настраивает webhook при старте либо запускает существующий polling lifecycle. */
@Slf4j
public class TelegramDeliveryLifecycle implements SmartLifecycle {
  private static final Duration INITIAL_BACKOFF = Duration.ofSeconds(1);
  private static final Duration MAX_BACKOFF = Duration.ofSeconds(30);
  private static final double JITTER = 0.2;
  private final TelegramClient client;
  private final @Nullable TelegramWebhookProperties webhook;
  private final @Nullable ChannelPollingLifecycle polling;
  private final ChannelPollingHealth health;
  private Thread registrationThread;
  private volatile boolean running;
  private volatile boolean ready;

  public TelegramDeliveryLifecycle(
      TelegramClient client,
      @Nullable TelegramWebhookProperties webhook,
      @Nullable ChannelPollingLifecycle polling,
      ChannelPollingHealth health) {
    this.client = client;
    this.webhook = webhook;
    this.polling = polling;
    this.health = health;
  }

  @Override
  public synchronized void start() {
    if (running) {
      return;
    }
    if (registrationThread != null && registrationThread.isAlive()) {
      throw new IllegalStateException("Предыдущий поток регистрации webhook ещё работает");
    }
    running = true;
    ready = false;
    try {
      if (webhook != null) {
        registrationThread =
            Thread.ofVirtual()
                .name("telegram-webhook-registration")
                .unstarted(this::registerWebhook);
        registrationThread.start();
        return;
      } else {
        if (polling == null) {
          throw new IllegalStateException("Telegram polling lifecycle is missing");
        }
        polling.start();
      }
      ready = true;
    } catch (RuntimeException exception) {
      // Ответ API и исходное исключение могут содержать секретные данные.
      log.error("Не удалось настроить доставку Telegram; требуется перезапуск");
      if (polling != null) {
        health.markPollFailure(
            Channel.TELEGRAM, new IllegalStateException("Telegram delivery setup failed"));
      }
    }
  }

  public boolean isReady() {
    return ready;
  }

  @Override
  public void stop() {
    Thread current;
    synchronized (this) {
      current = stopRegistration();
      if (polling != null) {
        polling.stop();
      }
    }
    if (current != null && current != Thread.currentThread()) {
      try {
        // HTTP-клиент ограничивает время запроса; не держим монитор во время ожидания.
        current.join(Duration.ofSeconds(15));
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
      if (current.isAlive()) {
        log.warn("Поток регистрации webhook Telegram ещё не завершился");
      }
    }
  }

  @Override
  public void stop(Runnable callback) {
    Thread current = stopRegistration();
    if (polling != null) {
      polling.stop(callback);
    } else if (current == null || !current.isAlive()) {
      callback.run();
    } else {
      Thread.ofVirtual()
          .name("telegram-webhook-stop")
          .start(() -> {
            boolean interrupted = false;
            while (current.isAlive()) {
              try {
                current.join();
              } catch (InterruptedException exception) {
                interrupted = true;
              }
            }
            if (interrupted) {
              Thread.currentThread().interrupt();
            }
            callback.run();
          });
    }
  }

  private synchronized Thread stopRegistration() {
    ready = false;
    running = false;
    if (registrationThread != null) {
      LockSupport.unpark(registrationThread);
    }
    return registrationThread;
  }

  private void registerWebhook() {
    Duration backoff = INITIAL_BACKOFF;
    while (running && !Thread.currentThread().isInterrupted()) {
      try {
        client.setWebhook(webhook.url(), webhook.secretToken());
        synchronized (this) {
          if (running) {
            ready = true;
          }
        }
        return;
      } catch (TelegramApiException exception) {
        if (!isRetryable(exception)) {
          log.error("Регистрация webhook Telegram отклонена; требуется исправить конфигурацию");
          return;
        }
        // Не выводим ответ API, URL или секреты даже при неожиданном содержимом ошибки.
        log.warn("Временная ошибка регистрации webhook Telegram; будет повтор");
        awaitRetry(retryDelay(backoff, exception.getRetryAfter()));
        backoff = Duration.ofMillis(Math.min(MAX_BACKOFF.toMillis(), backoff.toMillis() * 2));
      } catch (RuntimeException exception) {
        log.error("Не удалось зарегистрировать webhook Telegram; требуется перезапуск");
        return;
      }
    }
  }

  private boolean isRetryable(TelegramApiException exception) {
    if (exception.getKind() != TelegramApiException.Kind.API) {
      return true;
    }
    Integer status = exception.getHttpStatus();
    if (status == null || status < 400) {
      status = exception.getErrorCode();
    }
    return status == null || status == 429 || status >= 500 || status < 400;
  }

  /** Рассчитывает паузу регистрации; retry_after может превышать предел базового backoff. */
  static Duration retryDelay(Duration backoff, Integer retryAfter) {
    double random = ThreadLocalRandom.current().nextDouble();
    long baseMillis = backoff.toMillis();
    long delayMillis = Math.max(1, Math.round(baseMillis * (1 + (2 * random - 1) * JITTER)));
    if (retryAfter != null && retryAfter > 0) {
      // Нижнюю границу Telegram не уменьшаем;
      // положительный jitter снижает вероятность одновременных повторов разных реплик.
      delayMillis =
          Math.max(
              delayMillis,
              retryAfter.longValue() * 1000 + Math.round(baseMillis * random * JITTER));
    }
    return Duration.ofMillis(delayMillis);
  }

  /** Ожидание пробуждается при остановке; отдельный метод позволяет управлять временем в тестах. */
  void awaitRetry(Duration delay) {
    long remaining = delay.toNanos();
    while (remaining > 0 && running && !Thread.currentThread().isInterrupted()) {
      long started = System.nanoTime();
      LockSupport.parkNanos(this, remaining);
      remaining = Math.max(0, remaining - (System.nanoTime() - started));
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return Integer.MAX_VALUE - 101;
  }
}
