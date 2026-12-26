package ru.yandex.masterbot.adapter.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.port.ApplicationDetailsQuery.Evaluation;
import ru.yandex.masterbot.port.ApplicationDetailsQuery.TaskEvaluation;

/** Читает последнее задание оценки вместе с результатом. */
@Component
class EvaluationDetailsReader {

  private final JdbcClient jdbc;
  private final ObjectMapper mapper;

  EvaluationDetailsReader(JdbcClient jdbc, ObjectMapper mapper) {
    this.jdbc = jdbc;
    this.mapper = mapper;
  }

  Optional<Evaluation> findLatest(UUID applicationId) {
    return jdbc.sql(
            """
            SELECT j.status, j.last_error, r.result_payload
            FROM evaluation_jobs j
            LEFT JOIN evaluation_results r ON r.job_id = j.id
            WHERE j.application_id = :applicationId
            ORDER BY j.created_at DESC, j.id DESC
            LIMIT 1
            """)
        .param("applicationId", applicationId)
        .query((rs, row) ->
            toEvaluation(
                rs.getString("status"),
                rs.getString("last_error"),
                parse(rs.getString("result_payload"))))
        .optional();
  }

  private JsonNode parse(String payload) {
    if (payload == null) {
      return MissingNode.getInstance();
    }
    try {
      return mapper.readTree(payload);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Stored evaluation result is not valid JSON", e);
    }
  }

  private static Evaluation toEvaluation(String status, String lastError, JsonNode result) {
    List<TaskEvaluation> tasks =
        elements(result.path("tasksAssessment"))
            .map(task ->
                new TaskEvaluation(
                    text(task.path("task")),
                    text(task.path("category")),
                    text(task.path("reason"))))
            .toList();
    JsonNode degraded = result.path("degraded");
    return new Evaluation(
        status,
        lastError,
        text(result.path("recommendation")),
        texts(result.path("finalReasons")),
        tasks,
        texts(result.path("questions")),
        text(result.path("responseDraft")),
        degraded.isBoolean() ? degraded.booleanValue() : null,
        text(result.path("evaluatorVersion")),
        result.path("usage").path("promptTokens").asLong(),
        result.path("usage").path("completionTokens").asLong());
  }

  private static List<String> texts(JsonNode array) {
    return elements(array).filter(JsonNode::isTextual).map(JsonNode::textValue).toList();
  }

  private static Stream<JsonNode> elements(JsonNode array) {
    return array.isArray() ? StreamSupport.stream(array.spliterator(), false) : Stream.empty();
  }

  private static String text(JsonNode node) {
    return node.isTextual() ? node.textValue() : null;
  }
}
