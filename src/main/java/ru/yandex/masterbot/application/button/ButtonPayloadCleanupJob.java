package ru.yandex.masterbot.application.button;

import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.port.ButtonPayloadStore;

/** Периодически удаляет данные кнопок старше семи дней. */
@Component
public class ButtonPayloadCleanupJob {
  private static final Logger log = LoggerFactory.getLogger(ButtonPayloadCleanupJob.class);
  private static final Duration TTL = Duration.ofDays(7);

  private final ButtonPayloadStore payloadStore;
  private final Clock clock;

  public ButtonPayloadCleanupJob(ButtonPayloadStore payloadStore, Clock clock) {
    this.payloadStore = payloadStore;
    this.clock = clock;
  }

  @Scheduled(cron = "0 0 * * * *")
  public void cleanup() {
    int deleted = payloadStore.deleteOlderThan(clock.instant().minus(TTL));
    if (deleted > 0) {
      log.info("Удалено {} устаревших записей данных кнопок", deleted);
    }
  }
}
