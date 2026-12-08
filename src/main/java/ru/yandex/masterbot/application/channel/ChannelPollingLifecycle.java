package ru.yandex.masterbot.application.channel;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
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

  /**
   * Показывает, должен ли polling-поток продолжать работу.
   *
   * <p>Флаг устанавливается при запуске и сбрасывается при остановке. Фактическое состояние потока
   * дополнительно проверяется через {@link Thread#isAlive()}.
   */
  private final AtomicBoolean running = new AtomicBoolean(false);

  /**
   * Ссылка на polling-поток.
   *
   * <p>После вызова stop() ссылка не обнуляется, пока поток действительно не завершился. Это
   * позволяет не допустить повторного запуска второго потока, если предыдущий ещё выполняет
   * операцию или освобождает блокировку.
   */
  private volatile Thread thread;

  /**
   * Создаёт lifecycle-компонент для опроса указанного канала.
   *
   * @param source источник обновлений канала
   * @param cursorStore хранилище последнего успешно обработанного курсора
   * @param processor обработчик входящих событий
   * @param properties настройки интервалов polling и backoff
   * @param channelLock распределённая блокировка
   * @param pollingHealth компонент мониторинга состояния polling
   */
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

  /**
   * Запускает polling-поток.
   *
   * <p>Перед запуском проверяется, что предыдущий поток действительно завершился. Для выполнения
   * polling используется virtual thread.
   */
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
                // Сбрасываем состояние только после фактического завершения polling.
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
   * Останавливает polling-поток и ожидает его завершения не дольше stopTimeout.
   *
   * <p>Остановка является graceful: текущая операция и уже полученная пачка не прерываются. Поток
   * завершит обработку пачки и сохранит курсор, после чего не начнёт следующую итерацию.
   *
   * <p>Для пробуждения потока во время ожидания используется LockSupport.unpark().
   */
  @Override
  public synchronized void stop() {
    running.set(false);

    Thread current = thread;

    if (current == null || !current.isAlive()) {
      return;
    }

    // Пробуждаем поток, если он ожидает idle delay или backoff.
    // Текущий fetch или обработка события при этом не прерываются.
    LockSupport.unpark(current);

    if (current == Thread.currentThread()) {
      return;
    }

    try {
      long timeoutMillis = Math.max(1, properties.stopTimeout().toMillis());

      current.join(timeoutMillis);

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

  /**
   * Асинхронно останавливает polling-поток и вызывает callback после его завершения.
   *
   * <p>Spring использует этот метод при остановке контекста приложения. Callback вызывается после
   * завершения polling-потока, включая попытку освобождения распределённой блокировки.
   *
   * @param callback действие, которое необходимо выполнить после остановки
   */
  @Override
  public void stop(@NonNull Runnable callback) {
    Thread current;

    synchronized (this) {
      running.set(false);
      current = thread;

      if (current != null && current.isAlive()) {
        // Пробуждаем ожидание, не прерывая текущую операцию.
        LockSupport.unpark(current);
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
              // Продолжаем ожидание завершения.
              interrupted = true;
            }
          }

          if (interrupted) {
            Thread.currentThread().interrupt();
          }

          callback.run();
        });
  }

  /**
   * Возвращает фактическое состояние polling-компонента.
   *
   * @return true, если polling-поток работает и не запрошена его остановка
   */
  @Override
  public boolean isRunning() {
    Thread current = thread;

    return running.get() && current != null && current.isAlive();
  }

  /**
   * Возвращает фазу жизненного цикла Spring.
   *
   * <p>Высокое значение фазы позволяет запускать polling-компонент после большинства остальных
   * компонентов приложения и останавливать его раньше них.
   */
  @Override
  public int getPhase() {
    return Integer.MAX_VALUE - 100;
  }

  /**
   * Основной цикл работы polling-потока.
   *
   * <p>Сначала пытается получить распределённую блокировку. Если блокировка занята, экземпляр
   * остаётся в STANDBY и повторяет попытки с exponential backoff.
   *
   * <p>После получения блокировки запускается основной цикл polling. При завершении потока
   * блокировка освобождается.
   */
  private void poll() {
    Channel channel = source.channel();
    Duration backoff = properties.initialBackoff();
    boolean lockAcquired = false;

    // Поток уже запущен, даже если блокировка пока принадлежит другой реплике.
    pollingHealth.markPollingStarted(channel);

    try {
      // Ожидаем получения распределённой блокировки.
      while (running.get() && !Thread.currentThread().isInterrupted()) {
        try {
          lockAcquired = channelLock.tryAcquire(channel);

          if (lockAcquired) {
            pollingHealth.markLockAcquired(channel);

            log.info("Polling lock acquired for channel {}", channel);
            break;
          }

          // Блокировка занята: другой экземпляр приложения опрашивает канал.
          pollingHealth.markWaitingForLock(channel);

          if (waitBeforeRetry(backoff)) {
            return;
          }

          backoff = nextBackoff(backoff);

        } catch (Exception exception) {
          if (!running.get()) {
            return;
          }

          // Ошибка получения блокировки не является обычным ожиданием STANDBY.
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

      // Не начинаем polling, если блокировка не получена или поток остановлен.
      if (!lockAcquired || !running.get() || Thread.currentThread().isInterrupted()) {
        return;
      }

      log.info("Starting polling cycle for channel {}", channel);

      pollWhileLockAcquired(channel);

    } finally {
      // Блокировка освобождается при любом способе завершения polling-цикла.
      if (lockAcquired) {
        try {
          channelLock.release(channel);
          pollingHealth.markLockReleased(channel);

          log.info("Polling lock released for channel {}", channel);

        } catch (Exception exception) {
          // Не отмечаем блокировку освобождённой, если освобождение завершилось ошибкой.
          pollingHealth.markPollFailure(channel, exception);

          log.error("Failed to release polling lock for channel {}", channel, exception);
        }
      }

      log.info("Polling stopped for channel {}", channel);
    }
  }

  /**
   * Выполняет опрос канала, пока polling-поток владеет распределённой блокировкой.
   *
   * <p>На каждой итерации:
   *
   * <ol>
   *   <li>Проверяет владение блокировкой.
   *   <li>Читает последний сохранённый курсор.
   *   <li>Запрашивает следующую пачку обновлений.
   *   <li>Повторно проверяет владение блокировкой.
   *   <li>Обрабатывает все события из пачки.
   *   <li>Проверяет блокировку и сохраняет новый курсор, если все события обработаны.
   * </ol>
   *
   * <p>При ошибке обработки или сохранения курсор не изменяется. Цикл повторяет запрос с прежним
   * курсором после backoff.
   *
   * <p>При graceful shutdown текущая пачка завершается полностью.
   */
  private void pollWhileLockAcquired(Channel channel) {
    Duration backoff = properties.initialBackoff();

    while (running.get() && !Thread.currentThread().isInterrupted()) {
      try {
        // Перед каждым запросом проверяем владение advisory lock.
        assertLockHeld(channel);

        // Читаем последний подтверждённый курсор.
        String cursor = Objects.requireNonNullElse(cursorStore.get(channel), "");

        // Получаем следующую пачку обновлений.
        UpdateSource.Batch batch = source.fetch(cursor);

        // Проверяем корректность ответа источника.
        if (batch == null || batch.events() == null) {
          throw new IllegalStateException(
              "Update source returned an invalid batch for channel " + channel);
        }

        if (batch.nextCursor() == null) {
          throw new IllegalStateException(
              "Update source returned null next cursor for channel " + channel);
        }

        // Если лок потерян во время fetch, полученную пачку не обрабатываем.
        assertLockHeld(channel);

        // Обрабатываем все события пачки.
        // Сигнал graceful shutdown не прерывает обработку уже полученной пачки.
        boolean allResolved = processBatch(batch.events());

        if (!allResolved) {
          log.warn(
              "Not all events were resolved for channel {}. Cursor remains unchanged", channel);

          if (waitBeforeRetry(backoff)) {
            break;
          }

          backoff = nextBackoff(backoff);
          continue;
        }

        // Перед сохранением курсора ещё раз проверяем владение локом.
        assertLockHeld(channel);

        // Курсор сохраняется только после успешной обработки всей пачки.
        if (!Objects.equals(cursor, batch.nextCursor())) {
          cursorStore.save(channel, batch.nextCursor());

          log.debug("Saved cursor for channel {}: {}", channel, batch.nextCursor());
        }

        // Успешный цикл polling — сбрасываем backoff и обновляем health.
        backoff = properties.initialBackoff();
        pollingHealth.markPollSuccess(channel);

        // Если пачка пустая, ждём перед следующим запросом.
        if (batch.events().isEmpty() && isInterruptedWhileSleeping(properties.idleDelay())) {
          break;
        }

      } catch (ChannelLockLostException exception) {
        // При потере advisory lock продолжать polling нельзя.
        pollingHealth.markPollFailure(channel, exception);

        log.warn("Advisory lock was lost for channel {}. Stopping polling", channel, exception);

        break;

      } catch (Exception exception) {
        // Ошибка fetch, обработки инфраструктуры или сохранения курсора.
        // В частности, после ошибки cursorStore.save() следующий запрос
        // должен использовать прежний курсор.
        if (!running.get()) {
          break;
        }

        pollingHealth.markPollFailure(channel, exception);

        log.error("Polling failed for channel {}. Will retry after backoff", channel, exception);

        if (waitBeforeRetry(backoff)) {
          break;
        }

        backoff = nextBackoff(backoff);
      }
    }
  }

  /**
   * Проверяет, что текущий экземпляр всё ещё владеет advisory lock.
   *
   * <p>Ошибка проверки трактуется как потеря возможности подтвердить владение блокировкой. В такой
   * ситуации polling необходимо остановить.
   *
   * @param channel канал, для которого проверяется блокировка
   */
  private void assertLockHeld(Channel channel) {
    try {
      if (!channelLock.isHeld(channel)) {
        throw new ChannelLockLostException("Advisory lock is not held for channel " + channel);
      }
    } catch (ChannelLockLostException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new ChannelLockLostException(
          "Cannot verify advisory lock for channel " + channel, exception);
    }
  }

  /**
   * Обрабатывает все события одной полученной пачки.
   *
   * <p>Ошибка обработки одного события не мешает попытке обработать остальные события пачки.
   *
   * <p>Если хотя бы одно событие возвращает RETRY_WAIT, обработчик выбрасывает исключение или
   * возвращает null, вся пачка считается неразрешённой и курсор не продвигается.
   *
   * @param events события полученной пачки
   * @return true, если все события успешно обработаны и курсор можно продвинуть
   */
  private boolean processBatch(@NonNull List<IncomingEvent> events) {
    boolean allResolved = true;

    for (IncomingEvent event : events) {
      if (event == null) {
        allResolved = false;

        log.error("Update source returned a null event for channel {}", source.channel());
        continue;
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

          log.warn(
              "Event processing will be retried: channel={}, updateId={}",
              event.channel(),
              event.updateId());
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
   * Ожидает указанное время, пока polling не остановлен.
   *
   * <p>Ожидание можно досрочно завершить через LockSupport.unpark(). Это позволяет разбудить поток
   * при graceful shutdown, не прерывая выполняющийся fetch или обработку событий.
   *
   * @param duration продолжительность ожидания
   * @return true, если запрошена остановка или поток прерван
   */
  private boolean isInterruptedWhileSleeping(@NonNull Duration duration) {
    long remainingNanos = Math.max(0, duration.toNanos());

    while (remainingNanos > 0 && running.get() && !Thread.currentThread().isInterrupted()) {
      long startedAt = System.nanoTime();

      LockSupport.parkNanos(this, remainingNanos);

      long elapsedNanos = System.nanoTime() - startedAt;
      remainingNanos = Math.max(0, remainingNanos - elapsedNanos);
    }

    return !running.get() || Thread.currentThread().isInterrupted();
  }

  /**
   * Ожидает перед следующей попыткой с учётом случайного jitter.
   *
   * <p>Jitter позволяет распределить повторные запросы нескольких экземпляров приложения по времени
   * и уменьшить вероятность одновременных повторных обращений.
   *
   * @param backoff базовая продолжительность ожидания
   * @return true, если запрошена остановка или поток прерван
   */
  private boolean waitBeforeRetry(@NonNull Duration backoff) {
    return isInterruptedWhileSleeping(jittered(backoff));
  }

  /**
   * Увеличивает интервал ожидания в два раза.
   *
   * <p>Итоговое значение не может превышать maxBackoff.
   *
   * @param current текущий интервал ожидания
   * @return следующий интервал ожидания
   */
  private Duration nextBackoff(@NonNull Duration current) {
    long currentMillis = current.toMillis();
    long maxMillis = properties.maxBackoff().toMillis();

    long next = currentMillis >= maxMillis / 2 ? maxMillis : Math.min(currentMillis * 2, maxMillis);

    return Duration.ofMillis(next);
  }

  /**
   * Добавляет случайное отклонение к интервалу ожидания.
   *
   * <p>Размер отклонения определяется настройкой backoffJitter. Например, при значении 0.2
   * продолжительность ожидания может отличаться от базовой на величину до 20 процентов.
   *
   * @param duration базовая продолжительность ожидания
   * @return продолжительность ожидания с jitter
   */
  private Duration jittered(@NonNull Duration duration) {
    double factor =
        1.0 + (ThreadLocalRandom.current().nextDouble() * 2 - 1) * properties.backoffJitter();

    return Duration.ofMillis(Math.max(1, Math.round(duration.toMillis() * factor)));
  }

  /** Сигнализирует о потере распределённой блокировки или невозможности подтвердить её владение. */
  private static class ChannelLockLostException extends RuntimeException {

    private ChannelLockLostException(String message) {
      super(message);
    }

    private ChannelLockLostException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
