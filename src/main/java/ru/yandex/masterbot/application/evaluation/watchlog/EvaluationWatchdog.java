package ru.yandex.masterbot.application.evaluation.watchlog;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.port.out.EvaluationJobRepository;

/** Завершает задания оценки, которые слишком долго остаются без результата. */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvaluationWatchdog {

  private final EvaluationJobRepository evaluationJobRepository;
  private final Clock clock;

  @Value("${app.evaluation.timeout-minutes:60}")
  private long timeoutMinutes;

  /** Переводит просроченные задания в FAILED. */
  @Transactional
  public void failExpiredJobs() {
    if (timeoutMinutes <= 0) {
      throw new IllegalStateException("app.evaluation.timeout-minutes must be greater than zero");
    }

    Instant now = clock.instant();
    Instant deadline = now.minus(Duration.ofMinutes(timeoutMinutes));

    int failedCount = evaluationJobRepository.failExpiredJobs(now, deadline);

    if (failedCount > 0) {
      log.warn("Evaluation watchdog marked {} expired jobs as FAILED", failedCount);
    }
  }
}
