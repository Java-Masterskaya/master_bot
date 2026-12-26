package ru.yandex.masterbot.adapter.nats;

import io.nats.client.Connection;
import io.nats.client.JetStreamApiException;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.config.AppProperties;

@Component("nats")
@ConditionalOnProperty(name = "app.evaluation.enabled", havingValue = "true")
public class NatsHealthIndicator implements HealthIndicator {
  private static final Logger log = LoggerFactory.getLogger(NatsHealthIndicator.class);

  private final NatsConnector nats;
  private final AppProperties.Nats config;

  public NatsHealthIndicator(NatsConnector nats, AppProperties properties) {
    this.nats = nats;
    this.config = properties.nats();
  }

  @Override
  public Health health() {
    Connection connection;
    try {
      connection = nats.connection();
    } catch (IOException e) {
      return Health.down().withDetail("natsStatus", "NOT_CONNECTED").build();
    }
    Connection.Status status = connection.getStatus();
    if (status != Connection.Status.CONNECTED) {
      return Health.down().withDetail("natsStatus", status.name()).build();
    }

    try {
      connection.jetStreamManagement().getStreamInfo(config.stream().name());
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
