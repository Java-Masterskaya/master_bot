package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class TaskLoggingConfigTest {

  @Test
  void blockedTaskDoesNotStopOtherScheduledTasks() throws Exception {
    var scheduler = new TaskLoggingConfig().taskScheduler(task -> task);
    scheduler.initialize();
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch executed = new CountDownLatch(1);
    try {
      scheduler.submit(() -> release.await(10, TimeUnit.SECONDS));
      scheduler.execute(executed::countDown);

      assertThat(executed.await(2, TimeUnit.SECONDS)).isTrue();
    } finally {
      release.countDown();
      scheduler.shutdown();
    }
  }
}
