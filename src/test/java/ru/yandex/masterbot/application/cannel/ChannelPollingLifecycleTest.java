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

    // После остановки polling больше не может сохранить курсор.
    // При RETRY_WAIT вся пачка должна быть получена повторно.
    verify(cursorStore, never()).save(any(), anyString());

    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }

  @Test
  void shouldStopPollingThread() throws Exception {
    CountDownLatch fetchStarted = new CountDownLatch(1);

    when(source.fetch(anyString()))
        .thenAnswer(invocation -> {
          fetchStarted.countDown();

          // Имитируем долгий запрос к polling API.
          // CountDownLatch.await() реагирует на interrupt.
          new CountDownLatch(1).await();

          return new UpdateSource.Batch(List.of(), "cursor-2");
        });

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    lifecycle.start();

    try {
      // Ждём, пока polling-поток действительно войдёт в fetch().
      boolean started = fetchStarted.await(2, TimeUnit.SECONDS);

      assertTrue(started, "Polling должен начать fetch");

    } finally {
      // stop() должен прервать fetch, дождаться завершения потока
      // и освободить распределённую блокировку.
      lifecycle.stop();
    }

    assertFalse(lifecycle.isRunning(), "Polling должен завершиться после stop()");

    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }

  @Test
  void shouldNotAcquireLockMoreThanOnceDuringPolling() {
    var firstBatch = new UpdateSource.Batch(List.of(), "cursor-1");
    var secondBatch = new UpdateSource.Batch(List.of(), "cursor-1");

    when(source.fetch(anyString())).thenReturn(firstBatch, secondBatch);

    var lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      // Ждём нескольких обращений к источнику.
      verify(source, timeout(2_000).atLeast(2)).fetch(anyString());

    } finally {
      lifecycle.stop();
    }

    // Advisory lock не должен повторно захватываться между пачками.
    verify(channelLock, times(1)).tryAcquire(channel);
    verify(channelLock, times(1)).release(channel);
  }
}
