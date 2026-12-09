package ru.yandex.masterbot.application.cannel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.ChannelLock;
import ru.yandex.masterbot.port.UpdateSource;

@ExtendWith(MockitoExtension.class)
class ChannelPollingLifecycleTest {

  @Mock private UpdateSource source;

  @Mock private ChannelCursorStore cursorStore;

  @Mock private IncomingEventProcessor processor;

  @Mock private ChannelLock channelLock;

  @Mock private ChannelPollingHealth pollingHealth;

  private Channel channel;
  private IncomingEvent event;
  private AppProperties.Polling properties;

  @BeforeEach
  void setUp() {
    properties =
        new AppProperties.Polling(
            Duration.ofMillis(50),
            Duration.ofMillis(200),
            Duration.ofMillis(20),
            Duration.ofSeconds(2),
            0.0);

    channel = Channel.TELEGRAM;

    event =
        new IncomingEvent.Text(
            channel, "update-1", new ChannelUserRef(channel, "user-1", "chat-1", "Test"), "Привет");

    when(source.channel()).thenReturn(channel);

    // По умолчанию lifecycle успешно получает распределённую блокировку.
    when(channelLock.tryAcquire(channel)).thenReturn(true);

    // По умолчанию блокировка остаётся за текущим экземпляром.
    when(channelLock.isHeld(channel)).thenReturn(true);

    // Курсор остаётся стабильным, если тест явно не задаёт другое поведение.
    when(cursorStore.get(channel)).thenReturn("cursor-1");
  }

  @Test
  void shouldSaveCursorAfterSuccessfulBatch() throws InterruptedException {
    CountDownLatch secondFetchStarted = new CountDownLatch(1);
    AtomicInteger fetchCount = new AtomicInteger();

    var batch = new UpdateSource.Batch(List.of(event), "cursor-2");

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          if (fetchCount.getAndIncrement() == 0) {
            return batch;
          }

          // Второй запрос не должен повторно возвращать ту же пачку.
          // Это исключает повторное сохранение cursor-2.
          secondFetchStarted.countDown();

          throw new IllegalStateException("Simulated fetch failure");
        });

    when(processor.process(event)).thenReturn(IncomingEventProcessor.Outcome.PROCESSED);

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      // Ждём успешного сохранения курсора первой пачки.
      verify(cursorStore, timeout(2_000).times(1)).save(channel, "cursor-2");

      // Убеждаемся, что polling перешёл ко второму запросу.
      assertTrue(
          secondFetchStarted.await(2, TimeUnit.SECONDS),
          "Polling должен перейти к следующему запросу");

      verify(processor, times(1)).process(event);
    } finally {
      lifecycle.stop();
    }

    // Курсор первой успешно обработанной пачки сохранён ровно один раз.
    verify(cursorStore, times(1)).save(channel, "cursor-2");

    // Блокировка получена и освобождена ровно один раз.
    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }

  @Test
  void shouldStopPollingThreadAfterCurrentFetchCompletes() throws Exception {
    CountDownLatch fetchStarted = new CountDownLatch(1);
    CountDownLatch releaseFetch = new CountDownLatch(1);
    CountDownLatch stopFinished = new CountDownLatch(1);

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          fetchStarted.countDown();

          // Имитируем долгий запрос к polling API.
          // Graceful shutdown не прерывает текущий fetch.
          releaseFetch.await();

          return new UpdateSource.Batch(List.of(), "cursor-2");
        });

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    Thread stopper = null;

    try {
      lifecycle.start();

      // Ждём, пока polling-поток действительно войдёт в fetch().
      assertTrue(fetchStarted.await(2, TimeUnit.SECONDS), "Polling должен начать fetch");

      // Запрашиваем остановку из отдельного потока.
      // stop() должен дождаться завершения текущего fetch().
      stopper =
          Thread.ofVirtual()
              .start(() -> {
                try {
                  lifecycle.stop();
                } finally {
                  stopFinished.countDown();
                }
              });

      // Пока fetch заблокирован, остановка не должна завершиться.
      assertFalse(
          stopFinished.await(100, TimeUnit.MILLISECONDS),
          "Polling не должен завершиться до окончания текущего fetch");

      // Разрешаем fetch завершиться.
      releaseFetch.countDown();

      assertTrue(
          stopFinished.await(2, TimeUnit.SECONDS),
          "stop() должен дождаться завершения polling-потока");

      stopper.join();
    } finally {
      // Не оставляем fetch заблокированным даже при падении assertion.
      releaseFetch.countDown();

      if (stopper != null && stopper.isAlive()) {
        stopper.join(2_000);
      }

      lifecycle.stop();
    }

    assertFalse(lifecycle.isRunning(), "Polling должен завершиться после stop()");

    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }

  @Test
  void shouldNotAcquireLockMoreThanOnceDuringPolling() throws InterruptedException {
    CountDownLatch fetchesStarted = new CountDownLatch(2);

    var emptyBatch = new UpdateSource.Batch(List.of(), "cursor-1");

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          fetchesStarted.countDown();
          return emptyBatch;
        });

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      // Ждём нескольких обращений к источнику.
      assertTrue(
          fetchesStarted.await(2, TimeUnit.SECONDS),
          "Polling должен выполнить несколько запросов к источнику");
    } finally {
      lifecycle.stop();
    }

    // Advisory lock не должен повторно захватываться между обычными пачками.
    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }

  @Test
  void shouldReacquireLockAfterLockIsLost() throws InterruptedException {
    CountDownLatch secondLockAcquired = new CountDownLatch(1);
    CountDownLatch secondFetchStarted = new CountDownLatch(1);

    AtomicInteger acquireCount = new AtomicInteger();
    AtomicInteger heldCheckCount = new AtomicInteger();

    var emptyBatch = new UpdateSource.Batch(List.of(), "cursor-1");

    when(channelLock.tryAcquire(channel))
        .thenAnswer(invocation -> {
          int attempt = acquireCount.incrementAndGet();

          if (attempt == 2) {
            secondLockAcquired.countDown();
          }

          return true;
        });

    when(channelLock.isHeld(channel))
        .thenAnswer(invocation -> {
          // Первая проверка подтверждает наличие lock.
          // Следующая сообщает о его потере.
          // После повторного захвата блокировка снова доступна.
          int check = heldCheckCount.incrementAndGet();

          return check != 2;
        });

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          if (acquireCount.get() >= 2) {
            secondFetchStarted.countDown();
          }

          return emptyBatch;
        });

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      assertTrue(
          secondLockAcquired.await(2, TimeUnit.SECONDS),
          "После потери блокировки lifecycle должен повторить её получение");

      assertTrue(
          secondFetchStarted.await(2, TimeUnit.SECONDS),
          "После повторного получения блокировки polling должен продолжиться");
    } finally {
      lifecycle.stop();
    }

    // Первый захват и повторный захват после потери блокировки.
    verify(channelLock, atLeast(2)).tryAcquire(channel);

    // Освобождение выполняется при остановке lifecycle и при потере lock.
    verify(channelLock, atLeastOnce()).release(channel);

    // При потере lock курсор не должен сохраняться.
    verify(cursorStore, never()).save(any(), anyString());
  }

  @Test
  void shouldContinuePollingAfterLockCheckThrowsException() throws InterruptedException {
    CountDownLatch secondFetchStarted = new CountDownLatch(1);

    AtomicInteger acquireCount = new AtomicInteger();
    AtomicInteger heldCheckCount = new AtomicInteger();

    var emptyBatch = new UpdateSource.Batch(List.of(), "cursor-1");

    when(channelLock.tryAcquire(channel))
        .thenAnswer(invocation -> {
          acquireCount.incrementAndGet();
          return true;
        });

    when(channelLock.isHeld(channel))
        .thenAnswer(invocation -> {
          int check = heldCheckCount.incrementAndGet();

          if (check == 1) {
            // Имитируем ошибку проверки PostgreSQL-соединения.
            throw new IllegalStateException("PostgreSQL connection lost");
          }

          return true;
        });

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          secondFetchStarted.countDown();
          return emptyBatch;
        });

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      assertTrue(
          secondFetchStarted.await(2, TimeUnit.SECONDS),
          "После ошибки проверки лока polling должен восстановиться");

      assertTrue(
          lifecycle.isRunning(), "Polling-поток должен продолжать работу после потери соединения");

      assertTrue(
          acquireCount.get() >= 2,
          "После потери лока должна выполняться повторная попытка его получения");

    } finally {
      lifecycle.stop();
    }

    verify(channelLock, atLeast(2)).tryAcquire(channel);
    verify(source, atLeastOnce()).fetch(anyString());

    // Потерянная пачка не должна приводить к продвижению курсора.
    verify(cursorStore, never()).save(any(Channel.class), anyString());
  }

  @Test
  void shouldWaitAndReacquireLockWhenLockIsUnavailable() throws InterruptedException {
    CountDownLatch fetchStarted = new CountDownLatch(1);

    AtomicInteger acquireCount = new AtomicInteger();

    var emptyBatch = new UpdateSource.Batch(List.of(), "cursor-1");

    when(channelLock.tryAcquire(channel))
        .thenAnswer(invocation -> {
          int attempt = acquireCount.incrementAndGet();

          // Первые две попытки неуспешны:
          // блокировка принадлежит другому экземпляру.
          // Третья попытка успешна.
          return attempt >= 3;
        });

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          fetchStarted.countDown();
          return emptyBatch;
        });

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      assertTrue(
          fetchStarted.await(2, TimeUnit.SECONDS),
          "Polling должен начать работу после получения блокировки");

      assertTrue(
          acquireCount.get() >= 3,
          "Lifecycle должен повторять попытки получения занятой блокировки");

      assertTrue(
          lifecycle.isRunning(), "Polling должен продолжать работу после получения блокировки");

    } finally {
      lifecycle.stop();
    }

    verify(channelLock, atLeast(3)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }
}
