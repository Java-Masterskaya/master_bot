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
 *   <li>чтение текущего статуса события через {@code SELECT ... FOR UPDATE};
 *   <li>пропуск события, если оно уже находится в терминальном статусе;
 *   <li>бизнес-обработка через {@link DialogService}, включая изменение FSM и создание записей
 *       Outbox;
 *   <li>изменение статуса события на {@code PROCESSED}.
 * </ul>
 *
 * <p>Все операции выполняются в одной транзакции базы данных. Если любая операция завершается
 * технической ошибкой, транзакция откатывается целиком: регистрация Inbox, изменения состояния
 * диалога, записи Outbox и изменение статуса.
 *
 * <p>При повторном получении события обработка начинается заново. Уникальный ключ Inbox защищает от
 * повторной фиксации уже обработанных событий.
 *
 * <p>Класс не выбрасывает обычные технические исключения наружу: результат обработки передаётся
 * через {@link Outcome}, чтобы polling lifecycle мог определить, можно ли продвигать курсор.
 */
@Slf4j
@Service
public class IncomingEventProcessor {

  /** Результат обработки одного входящего события. */
  public enum Outcome {

    /**
     * Событие успешно обработано либо уже было обработано ранее. Повторная обработка не требуется.
     */
    PROCESSED,

    /**
     * Произошла техническая ошибка. Транзакция откатилась, событие необходимо получить повторно.
     */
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

    // REQUIRED используется по умолчанию:
    // если транзакция уже существует, обработка присоединится к ней;
    // иначе будет создана новая транзакция.
    this.businessTx = new TransactionTemplate(transactionManager);
  }

  /**
   * Обрабатывает одно входящее событие.
   *
   * <p>Регистрация Inbox, проверка статуса, обработка FSM, создание Outbox и изменение статуса
   * выполняются атомарно.
   *
   * @param event входящее событие из одного из каналов
   * @return результат обработки
   */
  public Outcome process(@NonNull IncomingEvent event) {
    try {
      Outcome outcome =
          businessTx.execute(status -> {
            Channel channel = event.channel();
            String updateId = event.updateId();

            /*
             * Шаг 1. Регистрируем событие в Inbox.
             *
             * INSERT ... ON CONFLICT DO NOTHING гарантирует,
             * что повторная регистрация события с тем же уникальным ключом
             * не создаст вторую запись.
             *
             * Регистрация выполняется внутри бизнес-транзакции.
             * Если дальнейшая обработка завершится ошибкой, INSERT откатится.
             */
            inbox.register(event);

            /*
             * Шаг 2. Читаем статус события с блокировкой строки.
             *
             * SELECT ... FOR UPDATE не позволяет двум параллельным
             * транзакциям одновременно обрабатывать одну запись Inbox.
             *
             * Блокировка удерживается до завершения текущей транзакции.
             */
            EventStatus currentStatus = inbox.statusOfForUpdate(channel, updateId);

            /*
             * Шаг 3. Проверяем, не было ли событие обработано ранее.
             *
             * PROCESSED и FAILED являются терминальными статусами.
             * Для таких событий повторно не запускаем FSM и не создаём Outbox.
             *
             * RECEIVED и PROCESSING не являются терминальными:
             * их можно обработать повторно.
             *
             * В частности, PROCESSING может остаться после предыдущего
             * незавершённого сценария обработки.
             */
            if (currentStatus.isTerminal()) {
              log.debug(
                  "Event already processed, skipping: channel={}, updateId={}, status={}",
                  channel,
                  updateId,
                  currentStatus);

              return Outcome.PROCESSED;
            }

            /*
             * Шаг 4. Выполняем бизнес-обработку.
             *
             * DialogService должен работать в той же транзакции:
             * - изменять состояние диалога (FSM);
             * - создавать необходимые записи Outbox.
             *
             * Репозитории и сервисы внутри DialogService не должны
             * открывать независимые транзакции с REQUIRES_NEW.
             *
             * OutboxStoreAdapter с Propagation.MANDATORY присоединяется
             * к текущей транзакции и не позволяет сохранить Outbox отдельно.
             */
            dialogService.onEvent(event);

            /*
             * Шаг 5. Отмечаем событие как обработанное.
             *
             * Этот статус фиксируется вместе с изменениями FSM и Outbox.
             * Если транзакция откатится, PROCESSED также не сохранится.
             */
            inbox.markProcessed(channel, updateId);

            return Outcome.PROCESSED;
          });

      /*
       * TransactionTemplate.execute() может вернуть null,
       * например, если callback не вернул результат.
       * Не считаем такой случай успешной обработкой.
       */
      return outcome != null ? outcome : Outcome.RETRY_WAIT;

    } catch (Exception exception) {
      /*
       * При технической ошибке TransactionTemplate откатывает транзакцию.
       *
       * Не пытаемся отдельно записать FAILED или изменить статус события:
       * ошибка может быть временной, поэтому источник должен повторно
       * доставить событие.
       *
       * Polling lifecycle получит RETRY_WAIT и не сохранит nextCursor
       * для пачки, обработанной не полностью.
       */
      log.error(
          "Event processing failed, event will be retried: channel={}, updateId={}",
          event.channel(),
          event.updateId(),
          exception);

      return Outcome.RETRY_WAIT;
    }
  }
}
