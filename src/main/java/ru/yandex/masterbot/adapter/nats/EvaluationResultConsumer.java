package ru.yandex.masterbot.adapter.nats;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.PullSubscribeOptions;
import java.io.IOException;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.evaluation.EvaluationResultService;
import ru.yandex.masterbot.config.AppProperties;

/** Читает результаты из durable-консьюмера JetStream. */
@Component
@ConditionalOnProperty(name = "app.nats.enabled", havingValue = "true", matchIfMissing = true)
public class EvaluationResultConsumer {

  private static final Logger log = LoggerFactory.getLogger(EvaluationResultConsumer.class);

  private final JetStream jetStream;
  private final AppProperties.Nats config;
  private final ObjectMapper objectMapper;
  private final EvaluationResultService results;
  private JetStreamSubscription subscription;

  public EvaluationResultConsumer(
      JetStream jetStream,
      AppProperties properties,
      ObjectMapper objectMapper,
      EvaluationResultService results) {
    this.jetStream = jetStream;
    this.config = properties.nats();
    this.objectMapper = objectMapper;
    this.results = results;
  }

  @Scheduled(fixedDelayString = "${app.nats.results-poll-delay:500}", initialDelay = 1000)
  public void poll() {
    try {
      if (subscription == null || !subscription.isActive()) {
        subscription =
            jetStream.subscribe(
                config.consumer().filterSubject(),
                PullSubscribeOptions.bind(config.stream().name(), config.consumer().name()));
      }
      for (Message message : subscription.fetch(1, Duration.ofMillis(500))) {
        consume(message);
      }
    } catch (IOException | JetStreamApiException | IllegalStateException e) {
      log.warn("Cannot poll evaluation results: {}", e.getClass().getSimpleName());
    }
  }

  void consume(Message message) throws IOException {
    try {
      results.accept(objectMapper.readTree(message.getData()));
    } catch (JacksonException | IllegalArgumentException e) {
      log.warn("Discarding malformed evaluation result");
      message.term();
      return;
    } catch (RuntimeException e) {
      log.error("Cannot store evaluation result: {}", e.getClass().getSimpleName());
      message.nakWithDelay(Duration.ofSeconds(5));
      return;
    }
    message.ack();
  }
}
