package ru.yandex.masterbot.port;

import java.time.Instant;
import java.util.Map;

/** Агрегированная статистика по заявкам. */
public interface ApplicationStatsQuery {

  Stats read(Instant asOf);

  /** Счётчики и медиана времени до первого решения на момент запроса. */
  record Stats(
      Map<String, Long> byStatus,
      Map<String, Long> bySource,
      long last7Days,
      long last30Days,
      Long medianTimeToDecisionSeconds,
      Map<String, Long> byRecommendation,
      long totalTokens) {}
}
