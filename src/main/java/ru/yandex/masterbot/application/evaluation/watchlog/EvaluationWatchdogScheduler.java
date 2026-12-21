package ru.yandex.masterbot.application.evaluation.watchlog;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EvaluationWatchdogScheduler {

  private final EvaluationWatchdog watchdog;

  @Scheduled(fixedDelayString = "${app.evaluation.watchdog-interval-ms:60000}")
  public void checkExpiredJobs() {
    watchdog.failExpiredJobs();
  }
}
