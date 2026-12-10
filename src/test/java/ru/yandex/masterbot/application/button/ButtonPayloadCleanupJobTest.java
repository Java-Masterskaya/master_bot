package ru.yandex.masterbot.application.button;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.port.ButtonPayloadStore;

class ButtonPayloadCleanupJobTest {

  @Test
  void calculatesThresholdSevenDaysBeforeCurrentTime() {
    ButtonPayloadStore store = mock(ButtonPayloadStore.class);
    Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:34:56Z"), ZoneOffset.UTC);
    ButtonPayloadCleanupJob job = new ButtonPayloadCleanupJob(store, clock);

    job.cleanup();

    verify(store).deleteOlderThan(Instant.parse("2026-12-03T12:34:56Z"));
  }
}
