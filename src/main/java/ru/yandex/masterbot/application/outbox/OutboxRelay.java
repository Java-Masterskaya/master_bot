package ru.yandex.masterbot.application.outbox;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

  private static final int BATCH_SIZE = 10;
  private static final Duration INITIAL_RETRY_DELAY = Duration.ofSeconds(5);
  private static final int MAX_BACKOFF_SHIFT = 20;

  /** Событие могло сутки ждать включения канала, поэтому одного возраста для отказа мало. */
  private static final int MIN_ATTEMPTS_BEFORE_EXPIRY = 10;

  private static final long DEFERRED_RETRY_DELAY_MILLIS = 30_000;

  private final OutboxStore store;
  private final Map<String, OutboxHandler> handlers;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Duration maxRetryDelay;
  private final Duration maxAge;

  public OutboxRelay(
      OutboxStore store,
      List<OutboxHandler> handlers,
      PlatformTransactionManager transactionManager,
      Clock clock,
      @Value("${app.outbox.max-retry-delay:PT5M}") Duration maxRetryDelay,
      @Value("${app.outbox.max-age:PT24H}") Duration maxAge) {
    this.store = store;
    this.transaction = new TransactionTemplate(transactionManager);
    this.clock = clock;
    this.maxRetryDelay = maxRetryDelay;
    this.maxAge = maxAge;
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
        if (!Objects.equals(event.lastError(), e.getMessage())) {
          log.warn(
              "Outbox event deferred: id={}, type={}, channel={}, reason={}",
              event.id(),
              event.type(),
              event.channel(),
              e.getMessage());
        }
        store.update(
            event.id(), "PENDING", event.attempts(), DEFERRED_RETRY_DELAY_MILLIS, e.getMessage());
        continue;
      } catch (DeliveryException e) {
        recordFailure(event, attempts, e.kind(), e.getMessage(), e.retryAfter());
        continue;
      } catch (RuntimeException e) {
        recordFailure(
            event,
            attempts,
            SendFailureKind.TRANSIENT,
            e.getClass().getSimpleName(),
            Optional.empty());
        continue;
      }
      store.update(event.id(), "SENT", attempts, 0, null);
    }
  }

  private void recordFailure(
      OutboxEvent event,
      int attempts,
      SendFailureKind kind,
      String error,
      Optional<Duration> retryAfter) {
    boolean expired =
        attempts > MIN_ATTEMPTS_BEFORE_EXPIRY
            && !clock.instant().isBefore(event.createdAt().plus(maxAge));
    if (kind == SendFailureKind.PERMANENT || expired) {
      store.update(event.id(), "FAILED", attempts, 0, error);
      return;
    }
    long backoffMillis =
        retryAfter
            .map(Duration::toMillis)
            .orElseGet(() ->
                Math.min(
                    INITIAL_RETRY_DELAY.toMillis() << Math.min(attempts - 1, MAX_BACKOFF_SHIFT),
                    maxRetryDelay.toMillis()));
    long jitterMillis = ThreadLocalRandom.current().nextLong(1_000);
    store.update(event.id(), "PENDING", attempts, backoffMillis + jitterMillis, error);
  }
}
