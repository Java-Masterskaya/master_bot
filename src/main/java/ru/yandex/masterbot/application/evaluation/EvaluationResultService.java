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
                SELECT j.status, a.number FROM evaluation_jobs j
                JOIN applications a ON a.id = j.application_id
                WHERE j.id = :id FOR UPDATE OF j
                """)
            .param("id", jobId)
            .query((rs, row) -> new Job(rs.getString("status"), rs.getLong("number")))
            .optional();
    if (job.isEmpty() || Set.of("COMPLETED", "FAILED").contains(job.get().status())) {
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
    return text.append("\nВопросов: ")
        .append(questions.isArray() ? questions.size() : 0)
        .toString();
  }

  private record Job(String status, long number) {}
}
