package ru.yandex.masterbot.application.channel;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.context.SmartLifecycle;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.ChannelLock;
import ru.yandex.masterbot.port.UpdateSource;

@Slf4j
public class ChannelPollingLifecycle implements SmartLifecycle {

  private final UpdateSource source;
  private final ChannelCursorStore cursorStore;
  private final IncomingEventProcessor processor;
  private final AppProperties.Polling properties;
  private final ChannelLock channelLock;
  private final ChannelPollingHealth pollingHealth;

  private final AtomicBoolean running = new AtomicBoolean(false);

  /**
   * Ссылка на polling-поток.
   *
   * <p>После stop() не обнуляется, пока поток действительно не завершился.
   */
  private volatile Thread thread;

  public ChannelPollingLifecycle(
      UpdateSource source,
      ChannelCursorStore cursorStore,
      IncomingEventProcessor processor,
      AppProperties.Polling properties,
      ChannelLock channelLock,
      ChannelPollingHealth pollingHealth) {

    this.source = Objects.requireNonNull(source);
    this.cursorStore = Objects.requireNonNull(cursorStore);
    this.processor = Objects.requireNonNull(processor);
    this.properties = Objects.requireNonNull(properties);
    this.channelLock = Objects.requireNonNull(channelLock);
    this.pollingHealth = Objects.requireNonNull(pollingHealth);
  }

  @Override
  public synchronized void start() {
    Thread previous = thread;

    if (previous != null && previous.isAlive()) {
      throw new IllegalStateException("Предыдущий polling-поток ещё работает: " + source.channel());
    }

    if (!running.compareAndSet(false, true)) {
      return;
    }

    thread =
        Thread.ofVirtual()
            .name("polling-" + source.channel().name().toLowerCase())
            .unstarted(() -> {
              try {
                poll();
              } finally {
                running.set(false);
                pollingHealth.markPollingStopped(source.channel());
              }
            });

    try {
      thread.start();
      log.info("Polling started for channel {}", source.channel());
    } catch (RuntimeException exception) {
      running.set(false);
      thread = null;
      throw exception;
    }
  }

  /**
   * Основной цикл опроса канала.
   *
   * <p>Получает распределённую блокировку и удерживает её до завершения polling-потока.
   */
  private void poll() {
    Channel channel = source.channel();
    Duration backoff = properties.initialBackoff();
    boolean lockAcquired = false;

    try {
      // Ожидаем получения распределённой блокировки.
      while (running.get() && !Thread.currentThread().isInterrupted()) {
        try {
          lockAcquired = channelLock.tryAcquire(channel);

          if (lockAcquired) {
            pollingHealth.markLockAcquired(channel);
            pollingHealth.markPollingStarted(channel);

            log.info("Polling lock acquired for channel {}", channel);
            break;
          }

          // Канал уже опрашивается другим экземпляром приложения.
          if (waitBeforeRetry(backoff)) {
            return;
          }

          backoff = nextBackoff(backoff);

        } catch (Exception exception) {
          if (!running.get()) {
            return;
          }

          pollingHealth.markPollFailure(channel, exception);

          log.error(
              "Failed to acquire polling lock for channel {}. Retrying in {}",
              channel,
              backoff,
              exception);

          if (waitBeforeRetry(backoff)) {
            return;
          }

          backoff = nextBackoff(backoff);
        }
      }

      if (!lockAcquired || !running.get() || Thread.currentThread().isInterrupted()) {
        return;
      }

      // Блокировка получена. Начинаем опрос канала.
      pollWhileLockAcquired(channel);

    } finally {
      if (lockAcquired) {
        try {
          channelLock.release(channel);
          pollingHealth.markLockReleased(channel);

          log.info("Polling lock released for channel {}", channel);

        } catch (Exception exception) {
          pollingHealth.markPollFailure(channel, exception);

          log.error("Failed to release polling lock for channel {}", channel, exception);
        }
      }

      log.info("Polling stopped for channel {}", channel);
    }
  }

  /**
   * Выполняет опрос, пока polling-поток владеет блокировкой.
   *
   * <p>Курсор продвигается только после успешной обработки всей пачки.
   */
  private void pollWhileLockAcquired(Channel channel) {
    Duration backoff = properties.initialBackoff();

    while (running.get() && !Thread.currentThread().isInterrupted()) {
      try {
        // Получаем последний сохранённый курсор.
        String cursor = Objects.requireNonNullElse(cursorStore.get(channel), "");

        // Получаем следующую пачку событий.
        UpdateSource.Batch batch = source.fetch(cursor);

        if (batch == null || batch.events() == null) {
          throw new IllegalStateException("Источник вернул некорректную пачку: " + channel);
        }

        if (batch.nextCursor() == null) {
          throw new IllegalStateException("Источник вернул null nextCursor: " + channel);
        }

        // Обрабатываем все события пачки.
        boolean allResolved = processBatch(batch.events());

        if (!allResolved) {
          // Хотя бы одно событие не обработано.
          // Курсор не двигаем, чтобы получить пачку повторно.
          log.warn("Batch has events awaiting retry: channel={}, cursor stays", channel);

          if (waitBeforeRetry(backoff)) {
            break;
          }

          backoff = nextBackoff(backoff);
          continue;
        }

        // Сохраняем курсор только после обработки всей пачки.
        if (!Objects.equals(cursor, batch.nextCursor())) {
          cursorStore.save(channel, batch.nextCursor());

          log.debug(
              "Cursor advanced: channel={}, oldCursor={}, newCursor={}",
              channel,
              cursor,
              batch.nextCursor());
        }

        // Успешная обработка сбрасывает backoff.
        backoff = properties.initialBackoff();

        pollingHealth.markPollSuccess(channel);

        // Если событий нет, делаем паузу перед следующим опросом.
        if (batch.events().isEmpty() && isInterruptedWhileSleeping(properties.idleDelay())) {
          break;
        }

      } catch (Exception exception) {
        if (!running.get()) {
          break;
        }

        // При ошибке курсор остаётся прежним.
        // Следующая попытка повторно получит эту пачку.
        pollingHealth.markPollFailure(channel, exception);

        log.error("Polling failed for channel {}. Retrying in {}", channel, backoff, exception);

        if (waitBeforeRetry(backoff)) {
          break;
        }

        backoff = nextBackoff(backoff);
      }
    }
  }

  /**
   * Обрабатывает все события полученной пачки.
   *
   * <p>Ошибка одного события не мешает обработке остальных.
   *
   * @return true, если все события обработаны и курсор можно продвинуть
   */
  private boolean processBatch(@NonNull List<IncomingEvent> events) {
    boolean allResolved = true;

    for (IncomingEvent event : events) {
      if (Thread.currentThread().isInterrupted() || !running.get()) {
        return false;
      }

      try {
        IncomingEventProcessor.Outcome outcome = processor.process(event);

        if (outcome == null) {
          allResolved = false;

          log.error(
              "Processor returned null outcome: channel={}, updateId={}",
              event.channel(),
              event.updateId());

        } else if (outcome == IncomingEventProcessor.Outcome.RETRY_WAIT) {
          allResolved = false;
        }

      } catch (Exception exception) {
        allResolved = false;

        log.error(
            "Failed to process event: channel={}, updateId={}",
            event.channel(),
            event.updateId(),
            exception);
      }
    }

    return allResolved;
  }

  /**
   * Ожидает указанное время.
   *
   * @return true, если поток был прерван во время ожидания
   */
  private boolean isInterruptedWhileSleeping(@NonNull Duration duration) {
    try {
      Thread.sleep(duration.toMillis());
      return false;
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      return true;
    }
  }

  /**
   * Ожидает перед повторной попыткой с учётом jitter.
   *
   * @return true, если поток был прерван во время ожидания
   */
  private boolean waitBeforeRetry(@NonNull Duration backoff) {
    return isInterruptedWhileSleeping(jittered(backoff));
  }

  /** Увеличивает backoff в два раза, но не выше maxBackoff. */
  private Duration nextBackoff(@NonNull Duration current) {
    long currentMillis = current.toMillis();
    long maxMillis = properties.maxBackoff().toMillis();

    long next = currentMillis >= maxMillis / 2 ? maxMillis : Math.min(currentMillis * 2, maxMillis);

    return Duration.ofMillis(next);
  }

  /** Добавляет случайный разброс к продолжительности ожидания. */
  private Duration jittered(@NonNull Duration duration) {
    double factor =
        1.0 + (ThreadLocalRandom.current().nextDouble() * 2 - 1) * properties.backoffJitter();

    return Duration.ofMillis(Math.max(1, Math.round(duration.toMillis() * factor)));
  }

  @Override
  public synchronized void stop() {
    running.set(false);

    Thread current = thread;

    if (current == null || !current.isAlive()) {
      return;
    }

    // Просим polling-поток завершиться.
    current.interrupt();

    try {
      current.join(properties.stopTimeout().toMillis());

      if (current.isAlive()) {
        log.warn(
            "Polling thread for {} did not stop within {}",
            source.channel(),
            properties.stopTimeout());
      }

    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();

      log.warn("Interrupted while stopping polling thread for {}", source.channel());
    }
  }

  @Override
  public void stop(@NonNull Runnable callback) {
    Thread current;

    synchronized (this) {
      running.set(false);
      current = thread;

      if (current != null && current.isAlive()) {
        current.interrupt();
      }
    }

    if (current == null || !current.isAlive()) {
      callback.run();
      return;
    }

    // Ожидаем фактического завершения polling-потока.
    Thread.ofVirtual()
        .name("polling-stop-" + source.channel().name().toLowerCase())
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

  @Override
  public boolean isRunning() {
    Thread current = thread;

    return running.get() && current != null && current.isAlive();
  }

  @Override
  public int getPhase() {
    return Integer.MAX_VALUE - 100;
  }
}
