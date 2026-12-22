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
@ConditionalOnProperty(name = "app.nats.enabled", havingValue = "true", matchIfMissing = true)
public class JetStreamInitializer {
  private static final Logger log = LoggerFactory.getLogger(JetStreamInitializer.class);

  private final JetStreamManagement jsm;
  private final AppProperties.Nats config;
  private volatile boolean initialized;

  public JetStreamInitializer(JetStreamManagement jsm, AppProperties properties) {
    this.jsm = jsm;
    this.config = properties.nats();
  }

  @EventListener(ApplicationReadyEvent.class)
  @Scheduled(fixedDelayString = "${app.nats.initialization-retry-delay:5000}")
  public void init() {
    if (initialized) {
      return;
    }

    try {
      ensureStream();
      ensureConsumer();
      initialized = true;
      log.info("NATS JetStream initialization completed");
    } catch (Exception exception) {
      log.warn(
          "NATS JetStream is not ready; initialization will be retried: {}",
          exception.getClass().getSimpleName());
    }
  }

  private void ensureStream() throws IOException, JetStreamApiException {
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

  private void ensureConsumer() throws IOException, JetStreamApiException {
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
