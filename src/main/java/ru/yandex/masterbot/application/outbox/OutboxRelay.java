package ru.yandex.masterbot.application.outbox;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.application.outbox.OutboxHandler.DeliveryDeferredException;
import ru.yandex.masterbot.application.outbox.OutboxHandler.DeliveryException;
import ru.yandex.masterbot.port.SendFailureKind;

/** Доставляет доступные события и планирует повтор временных ошибок. */
@Service
public class OutboxRelay {

  private static final int BATCH_SIZE = 10;
  private static final int MAX_ATTEMPTS = 5;
  private static final long DEFERRED_RETRY_DELAY_MILLIS = 30_000;

  private final OutboxStore store;
  private final Map<String, OutboxHandler> handlers;
  private final TransactionTemplate transaction;

  public OutboxRelay(
      OutboxStore store,
      List<OutboxHandler> handlers,
      PlatformTransactionManager transactionManager) {
    this.store = store;
    this.transaction = new TransactionTemplate(transactionManager);
    this.handlers =
        handlers.stream()
            .collect(Collectors.toUnmodifiableMap(OutboxHandler::eventType, Function.identity()));
  }

  @Scheduled(
      fixedDelayString = "${app.outbox.delay:PT5S}",
      initialDelayString = "${app.outbox.delay:PT5S}")
  public void deliverReady() {
    if (!handlers.isEmpty()) {
      transaction.executeWithoutResult(status -> deliverBatch());
    }
  }

  private void deliverBatch() {
    for (OutboxEvent event : store.lockReady(handlers.keySet(), BATCH_SIZE)) {
      int attempts = event.attempts() + 1;
      try {
        handlers.get(event.type()).deliver(event);
      } catch (DeliveryDeferredException e) {
        store.update(
            event.id(), "PENDING", event.attempts(), DEFERRED_RETRY_DELAY_MILLIS, e.getMessage());
        continue;
      } catch (DeliveryException e) {
        recordFailure(event, attempts, e.kind(), e.getMessage());
        continue;
      } catch (RuntimeException e) {
        recordFailure(event, attempts, SendFailureKind.TRANSIENT, e.getClass().getSimpleName());
        continue;
      }
      store.update(event.id(), "SENT", attempts, 0, null);
    }
  }

  private void recordFailure(OutboxEvent event, int attempts, SendFailureKind kind, String error) {
    if (kind == SendFailureKind.PERMANENT || attempts >= MAX_ATTEMPTS) {
      store.update(event.id(), "FAILED", attempts, 0, error);
      return;
    }
    long seconds = 5L << (attempts - 1);
    long jitterMillis = ThreadLocalRandom.current().nextLong(1_000);
    store.update(event.id(), "PENDING", attempts, seconds * 1_000 + jitterMillis, error);
  }
}
