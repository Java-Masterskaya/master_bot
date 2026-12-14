package ru.yandex.masterbot.adapter.telegram.webhook;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.config.TelegramWebhookProperties;
import ru.yandex.masterbot.domain.channel.Channel;

/** Настраивает webhook при старте либо запускает существующий polling lifecycle. */
@Slf4j
public class TelegramDeliveryLifecycle implements SmartLifecycle {
  private final TelegramClient client;
  private final @Nullable TelegramWebhookProperties webhook;
  private final @Nullable ChannelPollingLifecycle polling;
  private final ChannelPollingHealth health;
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
    running = true;
    try {
      if (webhook != null) {
        client.setWebhook(webhook.url(), webhook.secretToken());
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
  public synchronized void stop() {
    ready = false;
    running = false;
    if (polling != null) {
      polling.stop();
    }
  }

  @Override
  public void stop(Runnable callback) {
    ready = false;
    running = false;
    if (polling != null) {
      polling.stop(callback);
    } else {
      callback.run();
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
