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

/**
 * Управляет опросом одного канала мессенджера.
 *
 * <p>Поднимает виртуальный поток, который получает пачки событий, передаёт их в
 * IncomingEventProcessor и продвигает курсор только после разрешения всей пачки.
 *
 * <p>Временные ошибки приводят к повторному опросу с экспоненциальным backoff и jitter.
 *
 * <p>Распределённая блокировка канала удерживается на протяжении всего времени работы
 * polling-потока и освобождается только при его завершении.
 */
@Slf4j
public class ChannelPollingLifecycle implements SmartLifecycle {

  private final UpdateSource source;
  private final ChannelCursorStore cursorStore;
  private final IncomingEventProcessor processor;
  private final AppProperties.Polling properties;
  private final ChannelLock channelLock;
  private final ChannelPollingHealth pollingHealth;

  /** Флаг жизненного цикла: true от успешного start() до выхода потока из poll(). */
  private final AtomicBoolean running = new AtomicBoolean(false);

  /**
   * Ссылка на polling-поток. volatile: читается из isRunning()/stop() в других потоках.
   *
   * <p>После stop() не обнуляется даже при таймауте — застрявший поток должен быть виден следующему
   * вызову start().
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
    // Не допускаем запуск второго потока, пока предыдущий ещё работает.
    Thread previous = thread;

    if (previous != null && previous.isAlive()) {
      throw new IllegalStateException("Предыдущий polling-поток ещё работает: " + source.channel());
    }

    if (!running.compareAndSet(false, true)) {
      return;
    }

    // Создаём поток, но сначала сохраняем ссылку на него.
    thread =
        Thread.ofVirtual()
            .name("polling-" + source.channel().name().toLowerCase())
            .unstarted(() -> {
              try {
                poll();
              } finally {
                // Сбрасываем флаг при любом выходе из polling.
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
   * <p>Сначала пытается получить распределённую блокировку. После её получения удерживает
   * блокировку до остановки polling-потока.
   *
   * <p>Если другой экземпляр приложения уже опрашивает канал, текущий поток ожидает освобождения
   * блокировки и повторяет попытку.
   */
  private void poll() {
    Channel channel = source.channel();
    Duration backoff = properties.initialBackoff();
    boolean lockAcquired = false;

    try {
      // Получаем блокировку до начала опроса.
      while (running.get() && !Thread.currentThread().isInterrupted()) {
        try {
          lockAcquired = channelLock.tryAcquire(channel);

          if (lockAcquired) {
            pollingHealth.markLockAcquired(channel);
            pollingHealth.markPollingStarted(channel);

            log.info("Polling lock acquired for channel {}", channel);
            break;
          }

          // Другой экземпляр приложения уже опрашивает этот канал.
          sleep(jittered(backoff));
          backoff = nextBackoff(backoff);

        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
          return;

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

          sleepBeforeRetry(backoff);

          backoff = nextBackoff(backoff);
        }
      }

      // Блокировку получить не удалось или поток был остановлен.
      if (!lockAcquired || !running.get() || Thread.currentThread().isInterrupted()) {
        return;
      }

      // Блокировка уже получена. Теперь выполняем основной цикл polling,
      // не освобождая её между отдельными пачками.
      pollWhileLockAcquired(channel);

    } finally {
      if (lockAcquired) {
        try {
          channelLock.release(channel);

          pollingHealth.markLockReleased(channel);

          log.info("Polling lock released for channel {}", channel);

        } catch (Exception exception) {
          // Если освобождение завершилось ошибкой, состояние блокировки неизвестно.
          // Не отмечаем её освобождённой в health.
          pollingHealth.markPollFailure(channel, exception);

          log.error("Failed to release polling lock for channel {}", channel, exception);
        }
      }

      log.info("Polling stopped for channel {}", channel);
    }
  }

  /**
   * Выполняет опрос, пока polling-поток владеет распределённой блокировкой.
   *
   * <p>Ошибки получения пачки или сохранения курсора не приводят к завершению потока. После backoff
   * цикл повторяется с последнего сохранённого курсора.
   */
  private void pollWhileLockAcquired(Channel channel) {
    Duration backoff = properties.initialBackoff();

    while (running.get() && !Thread.currentThread().isInterrupted()) {
      try {
        // Cursor читаем после получения блокировки.
        String cursor = Objects.requireNonNullElse(cursorStore.get(channel), "");

        UpdateSource.Batch batch = source.fetch(cursor);

        // Проверяем корректность ответа источника.
        if (batch == null || batch.events() == null) {
          throw new IllegalStateException("Источник вернул некорректную пачку: " + channel);
        }

        if (batch.nextCursor() == null) {
          throw new IllegalStateException("Источник вернул null nextCursor: " + channel);
        }

        // Обрабатываем все события пачки.
        boolean allResolved = processBatch(batch.events());

        if (!allResolved) {
          // Есть события в RETRY_WAIT или произошла ошибка обработки.
          // Курсор не двигаем: вся пачка будет получена повторно.
          // Уже обработанные события отсеются через Inbox.
          log.warn("Batch has events awaiting retry: channel={}, cursor stays", channel);

          sleep(jittered(backoff));
          backoff = nextBackoff(backoff);
          continue;
        }

        // Курсор сохраняется только после разрешения всей пачки.
        if (!Objects.equals(cursor, batch.nextCursor())) {
          cursorStore.save(channel, batch.nextCursor());

          log.debug(
              "Cursor advanced: channel={}, oldCursor={}, newCursor={}",
              channel,
              cursor,
              batch.nextCursor());
        }

        // Успешный цикл сбрасывает backoff.
        backoff = properties.initialBackoff();

        pollingHealth.markPollSuccess(channel);

        // Если обновлений нет, не опрашиваем источник слишком часто.
        if (batch.events().isEmpty()) {
          sleep(properties.idleDelay());
        }

      } catch (InterruptedException exception) {
        // Штатная реакция на interrupt из stop().
        Thread.currentThread().interrupt();
        break;

      } catch (Exception exception) {
        if (!running.get()) {
          break;
        }

        // Ошибка polling или сохранения курсора.
        // Курсор остаётся на прежней позиции, поэтому пачка будет получена повторно.
        pollingHealth.markPollFailure(channel, exception);

        log.error("Polling failed for channel {}. Retrying in {}", channel, backoff, exception);

        try {
          sleep(jittered(backoff));
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          break;
        }

        backoff = nextBackoff(backoff);
      }
    }
  }

  /**
   * Передаёт все события пачки в процессор.
   *
   * <p>Ошибка одного события не мешает остальным: исходы каждого события процессор фиксирует сам.
   *
   * @return true, если каждое событие пачки терминально и курсор можно двигать
   */
  private boolean processBatch(@NonNull List<IncomingEvent> events) {
    boolean allResolved = true;

    for (IncomingEvent event : events) {
      // Остановка посреди пачки: события после прерывания не обработаны.
      // Пачка считается неразрешённой и вернётся после перезапуска.
      if (Thread.currentThread().isInterrupted() || !running.get()) {
        return false;
      }

      try {
        IncomingEventProcessor.Outcome outcome = processor.process(event);

        if (outcome == null) {
          allResolved = false;
          log.error(
              "Processor returned null outcome for event: channel={}, updateId={}",
              event.channel(),
              event.updateId());
        } else if (outcome == IncomingEventProcessor.Outcome.RETRY_WAIT) {
          allResolved = false;
        }

      } catch (Exception exception) {
        // Ошибка одного события не должна прерывать обработку остальных.
        // Вся пачка считается неразрешённой, поэтому cursor не сдвигается.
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
   * Ожидает перед повторной попыткой.
   *
   * <p>Прерывание во время ожидания не поглощается.
   */
  private void sleepBeforeRetry(Duration backoff) {
    try {
      sleep(jittered(backoff));
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }

  /** Экспоненциальный рост паузы с потолком maxBackoff. */
  private Duration nextBackoff(@NonNull Duration current) {
    long currentMillis = current.toMillis();
    long maxMillis = properties.maxBackoff().toMillis();

    long next = currentMillis >= maxMillis / 2 ? maxMillis : Math.min(currentMillis * 2, maxMillis);

    return Duration.ofMillis(next);
  }

  /** Случайный разброс паузы, чтобы polling-процессы не ретраили синхронными волнами. */
  private Duration jittered(@NonNull Duration duration) {
    double factor =
        1.0 + (ThreadLocalRandom.current().nextDouble() * 2 - 1) * properties.backoffJitter();

    // Пауза не может стать нулевой даже при малых значениях.
    return Duration.ofMillis(Math.max(1, Math.round(duration.toMillis() * factor)));
  }

  private void sleep(@NonNull Duration duration) throws InterruptedException {
    Thread.sleep(duration.toMillis());
  }

  @Override
  public synchronized void stop() {
    // Останавливаем основной цикл.
    running.set(false);

    Thread current = thread;

    if (current == null || !current.isAlive()) {
      return;
    }

    // Прерываем ожидание, polling и поддерживаемые interrupt HTTP-вызовы.
    current.interrupt();

    try {
      current.join(properties.stopTimeout().toMillis());

      if (current.isAlive()) {
        // Ссылку не обнуляем: start() не должен запустить второй поток,
        // пока предыдущий ещё работает.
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
    // Callback не вызывается, пока основной поток ещё работает.
    Thread.ofVirtual()
        .name("polling-stop-" + source.channel().name().toLowerCase())
        .start(() -> {
          boolean interrupted = false;

          while (current.isAlive()) {
            try {
              current.join();
            } catch (InterruptedException exception) {
              // Продолжаем ожидание завершения polling-потока.
              // Восстановим interrupt после выхода из цикла.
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
    // Проверяем и флаг, и живость потока.
    Thread current = thread;

    return running.get() && current != null && current.isAlive();
  }

  @Override
  public int getPhase() {
    // Высокая фаза: polling останавливается раньше компонентов с более низкой фазой.
    return Integer.MAX_VALUE - 100;
  }
}
