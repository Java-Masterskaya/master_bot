package ru.yandex.masterbot.application.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.intake.OutboxStore;
import ru.yandex.masterbot.config.AppProperties;

/** Сохраняет результат и уведомление в одной транзакции. */
@Service
public class EvaluationResultService {

  private static final Set<String> RECOMMENDATIONS =
      Set.of("accept", "reject", "clarify", "simplify", "expertise");

  private final JdbcClient jdbc;
  private final OutboxStore outbox;
  private final AppProperties.ManagersChat managers;

  public EvaluationResultService(JdbcClient jdbc, OutboxStore outbox, AppProperties properties) {
    this.jdbc = jdbc;
    this.outbox = outbox;
    this.managers = properties.managersChat();
  }

  @Transactional
  public void accept(JsonNode payload) {
    if (!(payload instanceof ObjectNode object)
        || !payload.path("schemaVersion").asText().matches("1\\.[0-9]+")
        || !Set.of("DONE", "FAILED").contains(payload.path("status").asText())) {
      throw new IllegalArgumentException("Invalid evaluation result envelope");
    }
    UUID jobId = UUID.fromString(payload.path("jobId").asText());
    boolean done = payload.path("status").asText().equals("DONE");
    ObjectNode result = object.deepCopy();
    String recommendation = result.path("recommendation").asText();
    if (done) {
      recommendation = RECOMMENDATIONS.contains(recommendation) ? recommendation : "expertise";
      result.put("recommendation", recommendation);
    } else {
      result.putNull("recommendation");
    }

    var job =
        jdbc.sql(
                """
                SELECT j.status, a.number,
                  EXISTS (SELECT 1 FROM evaluation_results r WHERE r.job_id = j.id) AS has_result,
                  EXISTS (SELECT 1 FROM evaluation_jobs newer
                          WHERE newer.application_id = j.application_id
                            AND newer.created_at > j.created_at) AS restarted
                FROM evaluation_jobs j
                JOIN applications a ON a.id = j.application_id
                WHERE j.id = :id FOR UPDATE OF j
                """)
            .param("id", jobId)
            .query((rs, row) ->
                new Job(
                    rs.getString("status"),
                    rs.getLong("number"),
                    rs.getBoolean("has_result"),
                    rs.getBoolean("restarted")))
            .optional();
    if (job.isEmpty() || !job.get().acceptsResult()) {
      return;
    }
    int inserted =
        jdbc.sql(
                """
                INSERT INTO evaluation_results (job_id, result_payload)
                VALUES (:id, CAST(:payload AS jsonb)) ON CONFLICT (job_id) DO NOTHING
                """)
            .param("id", jobId)
            .param("payload", result.toString())
            .update();
    if (inserted == 0) {
      return;
    }
    jdbc.sql(
            """
            UPDATE evaluation_jobs SET status = :status, updated_at = now(),
              completed_at = CASE WHEN :done THEN now() END, locked_at = NULL, locked_by = NULL,
              last_error = CASE WHEN :done THEN NULL ELSE 'Evaluation failed' END
            WHERE id = :id
            """)
        .param("status", done ? "COMPLETED" : "FAILED")
        .param("done", done)
        .param("id", jobId)
        .update();
    if (managers.chatId() != null && !managers.chatId().isBlank()) {
      String text =
          done
              ? summary(job.get().number(), recommendation, result)
              : "Не удалось оценить заявку №" + job.get().number();
      outbox.save(
          "EVALUATION_COMPLETED",
          managers.channel(),
          managers.chatId(),
          text,
          "evaluation:" + jobId + ":completed");
    }
  }

  private static String summary(long number, String recommendation, ObjectNode result) {
    StringBuilder text =
        new StringBuilder("Оценка заявки №%d: %s".formatted(number, recommendation));
    JsonNode reasons = result.path("finalReasons");
    if (reasons.isArray()) {
      for (int i = 0; i < Math.min(3, reasons.size()); i++) {
        JsonNode reason = reasons.get(i);
        if (reason.isTextual()) {
          String value = reason.textValue();
          int end =
              value.offsetByCodePoints(0, Math.min(240, value.codePointCount(0, value.length())));
          text.append("\n").append(value, 0, end);
        }
      }
    }
    JsonNode questions = result.path("questions");
    text.append("\nВопросов: ").append(questions.isArray() ? questions.size() : 0);
    if (result.path("degraded").asBoolean()) {
      text.append("\nОценка неполная: часть шагов не выполнена.");
    }
    return text.toString();
  }

  private record Job(String status, long number, boolean hasResult, boolean restarted) {

    /** Сторож закрывает задание без результата, поэтому опоздавший ответ ещё нужен. */
    boolean acceptsResult() {
      return switch (status) {
        case "COMPLETED" -> false;
        case "FAILED" -> !hasResult && !restarted;
        default -> true;
      };
    }
  }
}
