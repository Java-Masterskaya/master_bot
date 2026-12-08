package ru.yandex.masterbot.application.cannel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ru.yandex.masterbot.AbstractIntegrationTest;
import ru.yandex.masterbot.adapter.persistence.adapter.PostgresChannelLockAdapter;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.UpdateSource;

class PostgresChannelLockIntegrationTest extends AbstractIntegrationTest {

  private static final Channel CHANNEL = Channel.TELEGRAM;

  private static final String CURSOR = "cursor-1";

  @Autowired private DataSource dataSource;

  @Test
  void secondPollingInstanceAcquiresLockAfterFirstInstanceStops() throws Exception {

    // Два независимых экземпляра адаптера используют разные JDBC-соединения.
    // PostgreSQL разрешает получить блокировку только одному из них.
    PostgresChannelLockAdapter firstChannelLock = new PostgresChannelLockAdapter(dataSource);

    PostgresChannelLockAdapter secondChannelLock = new PostgresChannelLockAdapter(dataSource);

    ChannelCursorStore cursorStore = mock(ChannelCursorStore.class);

    IncomingEventProcessor processor = mock(IncomingEventProcessor.class);

    ChannelPollingHealth firstHealth = mock(ChannelPollingHealth.class);

    ChannelPollingHealth secondHealth = mock(ChannelPollingHealth.class);

    when(cursorStore.get(CHANNEL)).thenReturn(CURSOR);

    // Первый источник сигнализирует, когда первый polling начал работу.
    CountDownLatch firstFetchStarted = new CountDownLatch(1);

    // Второй источник сигнализирует о начале polling второго экземпляра.
    CountDownLatch secondFetchStarted = new CountDownLatch(1);

    UpdateSource firstSource = createEmptySource(firstFetchStarted);

    UpdateSource secondSource = createEmptySource(secondFetchStarted);

    AppProperties.Polling properties =
        new AppProperties.Polling(
            Duration.ofMillis(50),
            Duration.ofMillis(200),
            Duration.ofMillis(20),
            Duration.ofSeconds(2),
            0.0);

    ChannelPollingLifecycle firstLifecycle =
        new ChannelPollingLifecycle(
            firstSource, cursorStore, processor, properties, firstChannelLock, firstHealth);

    ChannelPollingLifecycle secondLifecycle =
        new ChannelPollingLifecycle(
            secondSource, cursorStore, processor, properties, secondChannelLock, secondHealth);

    try {
      // Запускаем первый экземпляр.
      firstLifecycle.start();

      // Убеждаемся, что первый экземпляр захватил блокировку
      // и действительно начал опрашивать источник.
      assertTrue(
          firstFetchStarted.await(5, TimeUnit.SECONDS), "Первый экземпляр должен начать polling");

      // Дополнительно проверяем владение PostgreSQL advisory lock.
      assertTrue(
          firstChannelLock.isHeld(CHANNEL), "Первый адаптер должен удерживать advisory lock");

      assertFalse(
          secondChannelLock.isHeld(CHANNEL), "Второй адаптер не должен удерживать advisory lock");

      // Запускаем второй экземпляр.
      secondLifecycle.start();

      // Пока первый экземпляр работает, второй не должен начать polling.
      assertFalse(
          secondFetchStarted.await(500, TimeUnit.MILLISECONDS),
          "Второй экземпляр не должен опрашивать канал, пока блокировка занята");

      // Проверяем, что первый экземпляр всё ещё владеет блокировкой.
      assertTrue(
          firstChannelLock.isHeld(CHANNEL),
          "Первый экземпляр должен продолжать удерживать advisory lock");

      assertFalse(
          secondChannelLock.isHeld(CHANNEL),
          "Второй экземпляр не должен получить занятую блокировку");

      // Останавливаем первый экземпляр.
      // Lifecycle должен освободить PostgreSQL advisory lock.
      firstLifecycle.stop();

      assertFalse(
          firstChannelLock.isHeld(CHANNEL),
          "Первый адаптер должен освободить advisory lock после остановки");

      // После освобождения блокировки второй экземпляр должен получить её
      // и начать polling.
      assertTrue(
          secondFetchStarted.await(5, TimeUnit.SECONDS),
          "Второй экземпляр должен начать polling после освобождения блокировки");

      assertTrue(secondChannelLock.isHeld(CHANNEL), "Второй адаптер должен получить advisory lock");

    } finally {
      // Останавливаем оба lifecycle, чтобы не оставлять фоновые потоки.
      firstLifecycle.stop();
      secondLifecycle.stop();

      // Дополнительно освобождаем блокировки, если lifecycle завершился
      // раньше ожидаемого или тест упал до штатного освобождения.
      firstChannelLock.release(CHANNEL);
      secondChannelLock.release(CHANNEL);
    }

    assertFalse(firstLifecycle.isRunning(), "Первый polling должен быть остановлен");

    assertFalse(secondLifecycle.isRunning(), "Второй polling должен быть остановлен");

    assertFalse(
        firstChannelLock.isHeld(CHANNEL),
        "Первый адаптер не должен удерживать advisory lock после завершения теста");

    assertFalse(
        secondChannelLock.isHeld(CHANNEL),
        "Второй адаптер не должен удерживать advisory lock после завершения теста");
  }

  /**
   * Создаёт источник, возвращающий пустые пачки.
   *
   * <p>Пустые пачки позволяют проверить исключительно владение блокировкой, не затрагивая обработку
   * событий.
   *
   * @param fetchStarted сигнализирует о первом вызове fetch()
   */
  private UpdateSource createEmptySource(CountDownLatch fetchStarted) {
    return new UpdateSource() {

      @Override
      public Channel channel() {
        return CHANNEL;
      }

      @Override
      public Batch fetch(String cursor) {
        fetchStarted.countDown();

        return new Batch(List.of(), CURSOR);
      }
    };
  }
}
