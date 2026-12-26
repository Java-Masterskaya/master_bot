package ru.yandex.masterbot.adapter.http.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.yandex.masterbot.adapter.http.admin.dto.StatsResponse;
import ru.yandex.masterbot.port.ApplicationStatsQuery;

/** HTTP-контроллер административной статистики. */
@RestController
@RequestMapping("/api/v1/stats")
@Tag(name = "Statistics", description = "Статистика по заявкам")
public class StatsController {

  private final ApplicationStatsQuery statsQuery;

  public StatsController(ApplicationStatsQuery statsQuery) {
    this.statsQuery = statsQuery;
  }

  @GetMapping
  @Operation(
      summary = "Получить статистику",
      description =
          "Возвращает счётчики заявок, медианное время до первого решения, "
              + "распределение по рекомендациям и расход токенов.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Статистика получена",
        content = @Content(schema = @Schema(implementation = StatsResponse.class))),
    @ApiResponse(
        responseCode = "401",
        description = "Отсутствует или неверный токен администратора",
        content = @Content)
  })
  public ResponseEntity<StatsResponse> getStats() {
    var stats = statsQuery.read(Instant.now());
    return ResponseEntity.ok(
        new StatsResponse(
            stats.byStatus(),
            stats.bySource(),
            stats.last7Days(),
            stats.last30Days(),
            stats.medianTimeToDecisionSeconds(),
            stats.byRecommendation(),
            stats.totalTokens()));
  }
}
