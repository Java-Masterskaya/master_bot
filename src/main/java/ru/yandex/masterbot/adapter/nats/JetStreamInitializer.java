package ru.yandex.masterbot.adapter.nats;

import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.StorageType;
import io.nats.client.api.StreamConfiguration;
import io.nats.client.api.StreamInfo;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.config.AppProperties;

@Component
@ConditionalOnProperty(name = "app.evaluation.enabled", havingValue = "true")
public class JetStreamInitializer {
  private static final Logger log = LoggerFactory.getLogger(JetStreamInitializer.class);

  private final NatsConnector nats;
  private final AppProperties.Nats config;
  private volatile boolean initialized;

  public JetStreamInitializer(NatsConnector nats, AppProperties properties) {
    this.nats = nats;
    this.config = properties.nats();
  }

  @EventListener(ApplicationReadyEvent.class)
  @Scheduled(fixedDelayString = "${app.nats.initialization-retry-delay:5000}")
  public void init() {
    if (initialized) {
      return;
    }

    try {
      nats.connect();
      JetStreamManagement jsm = nats.connection().jetStreamManagement();
      ensureStream(jsm);
      ensureConsumer(jsm);
      initialized = true;
      log.info("NATS JetStream initialization completed");
    } catch (Exception exception) {
      log.warn(
          "NATS JetStream is not ready; initialization will be retried: {}",
          exception.getClass().getSimpleName());
    }
  }

  private void ensureStream(JetStreamManagement jsm) throws IOException, JetStreamApiException {
    String name = config.stream().name();
    try {
      StreamInfo info = jsm.getStreamInfo(name);
      log.info(
          "Stream '{}' already exists, subjects={}", name, info.getConfiguration().getSubjects());

      if (!info.getConfiguration().getSubjects().containsAll(config.stream().subjects())) {
        log.warn(
            "Stream '{}' exists but subjects mismatch: expected={}, actual={}",
            name,
            config.stream().subjects(),
            info.getConfiguration().getSubjects());
      }
      return;
    } catch (JetStreamApiException e) {
      if (e.getErrorCode() != 404) {
        throw e;
      }
    }
    StreamConfiguration streamConfig =
        StreamConfiguration.builder()
            .name(name)
            .subjects(config.stream().subjects())
            .storageType(StorageType.File)
            .build();
    jsm.addStream(streamConfig);
    log.info("Stream '{}' created with subjects={}", name, config.stream().subjects());
  }

  private void ensureConsumer(JetStreamManagement jsm) throws IOException, JetStreamApiException {
    String stream = config.stream().name();
    String consumer = config.consumer().name();
    try {
      jsm.getConsumerInfo(stream, consumer);
      log.info("Consumer '{}/{}' already exists", stream, consumer);
    } catch (JetStreamApiException e) {
      if (e.getErrorCode() != 404) {
        throw e;
      }
      ConsumerConfiguration consumerConfig =
          ConsumerConfiguration.builder()
              .durable(consumer)
              .filterSubject(config.consumer().filterSubject())
              .build();
      jsm.addOrUpdateConsumer(stream, consumerConfig);
      log.info(
          "Consumer '{}/{}' created, filterSubject={}",
          stream,
          consumer,
          config.consumer().filterSubject());
    }
  }
}
