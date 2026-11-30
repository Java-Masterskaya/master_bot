package ru.yandex.masterbot.application.intake;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class IntakeIdempotencyCleanupJob {
  private static final Logger log = LoggerFactory.getLogger(IntakeIdempotencyCleanupJob.class);
  private static final Duration TTL = Duration.ofDays(7);

  private final IntakeIdempotencyStore idempotencyStore;

  public IntakeIdempotencyCleanupJob(IntakeIdempotencyStore idempotencyStore) {
    this.idempotencyStore = idempotencyStore;
  }

  @Scheduled(cron = "0 0 * * * *")
  public void cleanup() {
    int deleted = idempotencyStore.deleteOlderThan(Instant.now().minus(TTL));
    if (deleted > 0) {
      log.info("Deleted {} expired intake idempotency keys", deleted);
    }
  }
}
