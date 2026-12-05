package ru.yandex.masterbot.adapter.nats;

import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.config.AppProperties;

@Component("nats")
@ConditionalOnProperty(name = "app.nats.enabled", havingValue = "true", matchIfMissing = true)
public class NatsHealthIndicator implements HealthIndicator {
  private static final Logger log = LoggerFactory.getLogger(NatsHealthIndicator.class);

  private final Connection connection;
  private final JetStreamManagement jsm;
  private final AppProperties.Nats config;

  public NatsHealthIndicator(
      Connection connection, JetStreamManagement jsm, AppProperties properties) {
    this.connection = connection;
    this.jsm = jsm;
    this.config = properties.nats();
  }

  @Override
  public Health health() {
    Connection.Status status = connection.getStatus();
    if (status != Connection.Status.CONNECTED) {
      return Health.down().withDetail("natsStatus", status.name()).build();
    }

    try {
      jsm.getStreamInfo(config.stream().name());
    } catch (JetStreamApiException | IOException e) {
      log.warn("JetStream health probe failed: stream={}", config.stream().name(), e);
      return Health.down()
          .withDetail("natsStatus", "CONNECTED")
          .withDetail("stream", config.stream().name())
          .withDetail("error", e.getClass().getSimpleName())
          .build();
    }
    return Health.up()
        .withDetail("natsStatus", "CONNECTED")
        .withDetail("stream", config.stream().name())
        .build();
  }
}
