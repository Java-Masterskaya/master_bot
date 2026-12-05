package ru.yandex.masterbot.application.channel;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.application.dialog.DialogService;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.EventInbox;
import ru.yandex.masterbot.port.EventStatus;

/**
 * Атомарная обработка одного входящего события.
 *
 * <p>Вся обработка выполняется в одной транзакции:
 *
 * <ul>
 *   <li>регистрация события в Inbox через {@code ON CONFLICT DO NOTHING};
 *   <li>проверка статуса события;
 *   <li>бизнес-обработка через {@link DialogService};
 *   <li>пометка {@code PROCESSED}.
 * </ul>
 *
 * <p>Если приложение падает посередине, транзакция откатывается целиком: регистрация события,
 * бизнес-эффекты и статус. При повторном получении события обработка начнётся заново
 * (at-least-once), а уникальный ключ Inbox защитит от повторной фиксации уже обработанных событий.
 *
 * <p>Класс не бросает исключений наружу: исход передаётся через {@link Outcome}, чтобы цикл опроса
 * всегда получал ответ «что делать с курсором», а не падал сам.
 */
@Slf4j
@Service
public class IncomingEventProcessor {

  /** Исход обработки одного события. */
  public enum Outcome {
    /** Обработано успешно или уже было обработано ранее — терминально. */
    PROCESSED,

    /** Временный сбой: транзакция откатилась, событие нужно получить повторно. */
    RETRY_WAIT
  }

  private final EventInbox inbox;
  private final DialogService dialogService;
  private final TransactionTemplate businessTx;

  public IncomingEventProcessor(
      EventInbox inbox,
      DialogService dialogService,
      PlatformTransactionManager transactionManager) {

    this.inbox = inbox;
    this.dialogService = dialogService;

    this.businessTx = new TransactionTemplate(transactionManager);
  }

  /** Обрабатывает одно событие и возвращает его результат. */
  public Outcome process(@NonNull IncomingEvent event) {
    try {
      Outcome outcome =
          businessTx.execute(status -> {
            Channel channel = event.channel();
            String updateId = event.updateId();

            // Регистрация и вся дальнейшая обработка должны быть в одной транзакции.
            // Если обработка упадёт, INSERT тоже откатится.
            inbox.register(event);

            // Проверка статуса внутри бизнес-транзакции.
            EventStatus currentStatus = inbox.statusOfForUpdate(channel, updateId);

            // Повторно обрабатываем только нетерминальные события.
            // RECEIVED/PROCESSING проходят дальше: «осиротевший» PROCESSING после сбоя
            // — нормальный случай at-least-once, а не повод пропускать событие.
            if (currentStatus.isTerminal()) {
              return Outcome.PROCESSED;
            }

            dialogService.onEvent(event);

            // В одной транзакции с onEvent: падение после эффектов откатит и их,
            // и статус — при повторе событие обработается заново без «полуобработанных» следов.
            inbox.markProcessed(channel, updateId);

            return Outcome.PROCESSED;
          });

      // execute() возвращает null только при пустой транзакции.
      return outcome != null ? outcome : Outcome.RETRY_WAIT;

    } catch (Exception exception) {
      // Бизнес-транзакция откатилась целиком (регистрация Inbox + эффекты + markProcessed).
      // Не фиксируем техническую ошибку отдельной транзакцией:
      // событие должно прийти повторно от источника.
      log.error(
          "Event processing failed, event will be retried: channel={}, updateId={}",
          event.channel(),
          event.updateId(),
          exception);

      return Outcome.RETRY_WAIT;
    }
  }
}
