package ru.yandex.masterbot.adapter.telegram.outbound;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Ограничивает частоту исходящих сообщений Telegram. */
public final class TelegramRateLimiter {
  private static final long CHAT_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1);
  private static final long GLOBAL_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1) / 30;

  private final Map<String, Long> nextChatSendNanos = new HashMap<>();
  private long nextGlobalSendNanos = Long.MIN_VALUE;

  /** Ожидает свободный интервал для отправки сообщения в указанный чат. */
  public void acquire(String chatId) throws InterruptedException {
    long waitNanos = reserve(chatId);
    if (waitNanos > 0) {
      TimeUnit.NANOSECONDS.sleep(waitNanos);
    }
  }

  private synchronized long reserve(String chatId) {
    long now = System.nanoTime();

    nextChatSendNanos.entrySet().removeIf(entry -> entry.getValue() <= now);

    long chatSlot = nextChatSendNanos.getOrDefault(chatId, now);
    long slot = Math.max(now, Math.max(nextGlobalSendNanos, chatSlot));

    nextGlobalSendNanos = slot + GLOBAL_INTERVAL_NANOS;
    nextChatSendNanos.put(chatId, slot + CHAT_INTERVAL_NANOS);

    return slot - now;
  }
}
