package ru.yandex.masterbot.application.cannel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.application.dialog.DialogService;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.EventInbox;
import ru.yandex.masterbot.port.EventStatus;

@ExtendWith(MockitoExtension.class)
class IncomingEventProcessorTest {

  @Mock private EventInbox inbox;

  @Mock private DialogService dialogService;

  @Mock private PlatformTransactionManager transactionManager;

  @Mock private TransactionStatus transactionStatus;

  private IncomingEventProcessor processor;
  private IncomingEvent event;

  @BeforeEach
  void setUp() {
    // Имитируем открытие транзакции без настоящей базы данных.
    when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);

    event =
        new IncomingEvent.Text(
            Channel.TELEGRAM,
            "update-1",
            new ChannelUserRef(Channel.TELEGRAM, "user-1", "chat-1", "Test"),
            "Привет");

    processor = new IncomingEventProcessor(inbox, dialogService, transactionManager);
  }

  @Test
  void shouldProcessNewEvent() {
    // После регистрации новое событие имеет статус RECEIVED.
    when(inbox.statusOfForUpdate(Channel.TELEGRAM, "update-1")).thenReturn(EventStatus.RECEIVED);

    IncomingEventProcessor.Outcome outcome = processor.process(event);

    assertEquals(IncomingEventProcessor.Outcome.PROCESSED, outcome);

    verify(inbox).register(event);
    verify(inbox).statusOfForUpdate(Channel.TELEGRAM, "update-1");
    verify(dialogService).onEvent(event);
    verify(inbox).markProcessed(Channel.TELEGRAM, "update-1");

    verify(transactionManager).commit(transactionStatus);
    verify(transactionManager, never()).rollback(transactionStatus);
  }

  @Test
  void shouldNotProcessAlreadyProcessedEvent() {
    // Событие уже обработано ранее.
    when(inbox.statusOfForUpdate(Channel.TELEGRAM, "update-1")).thenReturn(EventStatus.PROCESSED);

    IncomingEventProcessor.Outcome outcome = processor.process(event);

    // Повторная обработка считается успешной: событие терминальное.
    assertEquals(IncomingEventProcessor.Outcome.PROCESSED, outcome);

    // Inbox проверен, бизнес-логика повторно не вызывается.
    verify(inbox).register(event);
    verify(inbox).statusOfForUpdate(Channel.TELEGRAM, "update-1");
    verify(dialogService, never()).onEvent(any());
    verify(inbox, never()).markProcessed(any(), anyString());

    // Транзакция успешно завершается.
    verify(transactionManager).commit(transactionStatus);
    verify(transactionManager, never()).rollback(transactionStatus);
  }

  @Test
  void shouldReturnRetryWaitWhenProcessingFails() {
    // Событие новое и готово к обработке.
    when(inbox.statusOfForUpdate(Channel.TELEGRAM, "update-1")).thenReturn(EventStatus.RECEIVED);

    // Имитируем техническую ошибку во время бизнес-обработки.
    doThrow(new RuntimeException("Database error")).when(dialogService).onEvent(event);

    IncomingEventProcessor.Outcome outcome = processor.process(event);

    // При ошибке событие должно быть получено повторно.
    assertEquals(IncomingEventProcessor.Outcome.RETRY_WAIT, outcome);

    verify(inbox).register(event);
    verify(inbox).statusOfForUpdate(Channel.TELEGRAM, "update-1");
    verify(dialogService).onEvent(event);

    // Статус PROCESSED не должен быть установлен.
    verify(inbox, never()).markProcessed(any(), anyString());

    // Все изменения транзакции откатываются.
    verify(transactionManager).rollback(transactionStatus);
    verify(transactionManager, never()).commit(transactionStatus);
  }

  @Test
  void shouldNotProcessFailedEvent() {
    // FAILED — терминальный статус, автоматического повтора не будет.
    when(inbox.statusOfForUpdate(Channel.TELEGRAM, "update-1")).thenReturn(EventStatus.FAILED);

    IncomingEventProcessor.Outcome outcome = processor.process(event);

    assertEquals(IncomingEventProcessor.Outcome.PROCESSED, outcome);

    verify(inbox).register(event);
    verify(inbox).statusOfForUpdate(Channel.TELEGRAM, "update-1");

    // Терминальное событие не передаётся в DialogService.
    verify(dialogService, never()).onEvent(any());
    verify(inbox, never()).markProcessed(any(), anyString());

    verify(transactionManager).commit(transactionStatus);
    verify(transactionManager, never()).rollback(transactionStatus);
  }

  @Test
  void shouldReturnRetryWaitWhenInboxStatusIsMissing() {
    // Если после регистрации строка не найдена, это нарушение целостности.
    when(inbox.statusOfForUpdate(Channel.TELEGRAM, "update-1")).thenReturn(null);

    IncomingEventProcessor.Outcome outcome = processor.process(event);

    assertEquals(IncomingEventProcessor.Outcome.RETRY_WAIT, outcome);

    verify(inbox).register(event);
    verify(inbox).statusOfForUpdate(Channel.TELEGRAM, "update-1");

    // До бизнес-обработки дело не доходит.
    verify(dialogService, never()).onEvent(any());
    verify(inbox, never()).markProcessed(any(), anyString());

    // Ошибка приводит к откату регистрации и остальных изменений.
    verify(transactionManager).rollback(transactionStatus);
    verify(transactionManager, never()).commit(transactionStatus);
  }
}
