package ru.yandex.masterbot.application.evaluation.watchlog;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import ru.yandex.masterbot.port.out.EvaluationJobRepository;

@ExtendWith(MockitoExtension.class)
class EvaluationWatchdogTest {

  private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");
  private static final long TIMEOUT_MINUTES = 10;

  @Mock private EvaluationJobRepository evaluationJobRepository;

  private EvaluationWatchdog watchdog;

  @BeforeEach
  void setUp() {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    watchdog = new EvaluationWatchdog(evaluationJobRepository, clock);

    ReflectionTestUtils.setField(watchdog, "timeoutMinutes", TIMEOUT_MINUTES);
  }

  @Test
  void failExpiredJobs_passesCorrectDeadlineToRepository() {
    // when
    watchdog.failExpiredJobs();

    // then
    Instant expectedDeadline = Instant.parse("2026-11-24T09:50:00Z");

    verify(evaluationJobRepository).failExpiredJobs(NOW, expectedDeadline);
  }

  @Test
  void failExpiredJobs_throwsExceptionWhenTimeoutIsZero() {
    // given
    ReflectionTestUtils.setField(watchdog, "timeoutMinutes", 0L);

    // when / then
    assertThrows(IllegalStateException.class, () -> watchdog.failExpiredJobs());

    verifyNoInteractions(evaluationJobRepository);
  }

  @Test
  void failExpiredJobs_throwsExceptionWhenTimeoutIsNegative() {
    // given
    ReflectionTestUtils.setField(watchdog, "timeoutMinutes", -1L);

    // when / then
    assertThrows(IllegalStateException.class, () -> watchdog.failExpiredJobs());

    verifyNoInteractions(evaluationJobRepository);
  }
}
