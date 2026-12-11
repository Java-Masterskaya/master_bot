package ru.yandex.masterbot.application.cannel;

import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.internal.verification.VerificationModeFactory.times;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ru.yandex.masterbot.adapter.persistence.repository.ChannelInboxJpaRepository;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.application.channel.ChannelPollingHealth;
import ru.yandex.masterbot.application.channel.ChannelPollingLifecycle;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.application.dialog.DialogService;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.ChannelLock;
import ru.yandex.masterbot.port.EventInbox;
import ru.yandex.masterbot.port.EventStatus;
import ru.yandex.masterbot.port.UpdateSource;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

class ChannelPollingRecoveryIntegrationTest extends AbstractIntegrationTest {

  @Autowired private IncomingEventProcessor processor;

  @Autowired private EventInbox eventInbox;

  @Autowired private ChannelInboxJpaRepository inboxRepository;

  @MockitoSpyBean private DialogService dialogService;

  private static final Channel CHANNEL = Channel.TELEGRAM;

  private static final String INITIAL_CURSOR = "cursor-1";

  private static final String NEXT_CURSOR = "cursor-2";

  private IncomingEvent event;

  private AtomicInteger fetchCount;

  @BeforeEach
  void setUp() {
    inboxRepository.deleteAll();

    event =
        new IncomingEvent.Text(
            CHANNEL, "update-1", new ChannelUserRef(CHANNEL, "user-1", "chat-1", "Test"), "Привет");

    fetchCount = new AtomicInteger();
  }

  @Test
  void retriesBatchAfterCursorSaveFailureWithoutRepeatingBusinessProcessing() {

    // Источник повторно возвращает одну и ту же пачку,
    // пока курсор не будет успешно сохранён.
    UpdateSource source = getSource(fetchCount);

    // Первый вызов save() завершается ошибкой.
    // Второй вызов успешно сохраняет новый курсор.
    FailingOnceChannelCursorStore cursorStore = new FailingOnceChannelCursorStore(INITIAL_CURSOR);

    ChannelLock channelLock = mock(ChannelLock.class);
    ChannelPollingHealth pollingHealth = mock(ChannelPollingHealth.class);

    // Разрешаем lifecycle получить распределённую блокировку канала.
    when(channelLock.tryAcquire(CHANNEL)).thenReturn(true);

    // Подтверждаем, что lifecycle удерживает блокировку на протяжении polling-цикла.
    when(channelLock.isHeld(CHANNEL)).thenReturn(true);

    AppProperties.Polling properties =
        new AppProperties.Polling(
            Duration.ofMillis(50),
            Duration.ofMillis(200),
            Duration.ofMillis(20),
            Duration.ofSeconds(2),
            0.0);

    ChannelPollingLifecycle lifecycle =
        new ChannelPollingLifecycle(
            source, cursorStore, processor, properties, channelLock, pollingHealth);

    try {
      lifecycle.start();

      // Ждём, пока второй вызов сохранения курсора завершится успешно.
      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> Assertions.assertEquals(NEXT_CURSOR, cursorStore.get(CHANNEL)));

      // Проверяем, что после ошибки сохранения источник был вызван повторно.
      await()
          .atMost(Duration.ofSeconds(2))
          .untilAsserted(() -> Assertions.assertTrue(fetchCount.get() >= 2));

    } finally {
      lifecycle.stop();
    }

    // Курсор продвинулся только после успешной обработки пачки.
    Assertions.assertEquals(NEXT_CURSOR, cursorStore.get(CHANNEL));

    // Первая попытка сохранения завершилась ошибкой, вторая — успешно.
    Assertions.assertEquals(2, cursorStore.saveAttempts());

    // Пачка была получена повторно.
    Assertions.assertTrue(fetchCount.get() >= 2);

    // Несмотря на повторную доставку, бизнес-логика выполнилась только один раз.
    verify(dialogService, times(1)).onEvent(event);

    // В Inbox находится одна запись.
    Assertions.assertEquals(1, inboxRepository.count());

    // Событие имеет терминальный статус PROCESSED.
    EventStatus status = eventInbox.statusOf(CHANNEL, event.updateId());

    Assertions.assertEquals(EventStatus.PROCESSED, status);

    // Распределённая блокировка захватывается один раз на весь lifecycle.
    verify(channelLock, times(1)).tryAcquire(CHANNEL);
    verify(channelLock, times(1)).release(CHANNEL);
  }

  private UpdateSource getSource(AtomicInteger fetchCount) {

    return new UpdateSource() {

      @Override
      public Channel channel() {
        return CHANNEL;
      }

      @Override
      public Batch fetch(String cursor) {
        fetchCount.incrementAndGet();

        if (INITIAL_CURSOR.equals(cursor)) {
          return new Batch(List.of(event), NEXT_CURSOR);
        }

        if (NEXT_CURSOR.equals(cursor)) {
          return new Batch(List.of(), NEXT_CURSOR);
        }

        throw new IllegalArgumentException("Unexpected cursor: " + cursor);
      }
    };
  }

  /**
   * Тестовое хранилище курсора.
   *
   * <p>Первое сохранение намеренно завершается ошибкой. Все последующие сохранения проходят
   * успешно.
   */
  private static class FailingOnceChannelCursorStore implements ChannelCursorStore {

    private final AtomicInteger saveAttempts = new AtomicInteger();

    private volatile String cursor;

    private FailingOnceChannelCursorStore(String initialCursor) {
      this.cursor = initialCursor;
    }

    @Override
    public String get(@NonNull Channel channel) {
      return cursor;
    }

    @Override
    public void save(@NonNull Channel channel, @NonNull String nextCursor) {
      int attempt = saveAttempts.incrementAndGet();

      if (attempt == 1) {
        throw new IllegalStateException("Simulated cursor save failure");
      }

      cursor = nextCursor;
    }

    int saveAttempts() {
      return saveAttempts.get();
    }
  }
}
