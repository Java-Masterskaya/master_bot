package ru.yandex.masterbot.application.cannel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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

    // Разрешаем lifecycle получить распределённую блокировку канала.
    // Блокировка должна удерживаться до остановки polling-потока.
    when(channelLock.tryAcquire(channel)).thenReturn(true);

    // Подтверждаем, что lifecycle удерживает блокировку.
    // Проверка выполняется перед чтением, обработкой и сохранением курсора.
    when(channelLock.isHeld(channel)).thenReturn(true);

    // Первый вызов — начальный курсор, последующие — актуальный курсор.
    when(cursorStore.get(channel)).thenReturn("cursor-1", "cursor-2");
  }

  @Test
  void shouldSaveCursorAfterSuccessfulBatch() {
    var batch = new UpdateSource.Batch(List.of(event), "cursor-2");
    var emptyBatch = new UpdateSource.Batch(List.of(), "cursor-2");

    when(source.fetch(anyString())).thenReturn(batch, emptyBatch);

    when(processor.process(event)).thenReturn(IncomingEventProcessor.Outcome.PROCESSED);

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      // Курсор сохраняется только после успешной обработки всей пачки.
      verify(cursorStore, timeout(2_000)).save(channel, "cursor-2");

    } finally {
      // Останавливаем поток, чтобы он не продолжал polling во время проверок.
      lifecycle.stop();
    }

    verify(processor, times(1)).process(event);
    verify(cursorStore, times(1)).save(channel, "cursor-2");

    // Блокировка захватывается один раз на весь lifecycle и освобождается при остановке.
    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }

  @Test
  void shouldNotSaveCursorWhenEventNeedsRetry() {
    var batch = new UpdateSource.Batch(List.of(event), "cursor-2");

    when(source.fetch(anyString())).thenReturn(batch);

    when(processor.process(event)).thenReturn(IncomingEventProcessor.Outcome.RETRY_WAIT);

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      // Подтверждаем, что событие действительно дошло до процессора.
      verify(processor, timeout(2_000)).process(event);

    } finally {
      lifecycle.stop();
    }

    // После RETRY_WAIT курсор не должен продвигаться.
    // При следующем polling событие должно быть получено повторно.
    verify(cursorStore, never()).save(any(), anyString());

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
      boolean started = fetchStarted.await(2, TimeUnit.SECONDS);

      assertTrue(started, "Polling должен начать fetch");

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

    // Advisory lock не должен повторно захватываться между пачками.
    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }
}
